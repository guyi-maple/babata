package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.agent.config.InteractiveTools;
import cc.guyimaple.project.babata.device.domain.entity.DeviceCapabilityEntity;
import cc.guyimaple.project.babata.device.domain.entity.DeviceEntity;
import cc.guyimaple.project.babata.device.domain.repository.DeviceCapabilityRepository;
import cc.guyimaple.project.babata.device.domain.repository.DeviceRepository;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import cc.guyimaple.project.babata.device.domain.entity.DeviceConnectorEntity;
import cc.guyimaple.project.babata.device.domain.repository.DeviceConnectorRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证交互工具的发现、连接绑定、单次投递和结果归属。 */
class DeviceToolsTest {
    private final DeviceConnectorRepository connectors = mock(DeviceConnectorRepository.class);
    private final DeviceAccess access = new DeviceAccess(connectors, Clock.systemUTC());
    private final DeviceConnectorEntity instance = new DeviceConnectorEntity();

    @org.junit.jupiter.api.BeforeEach
    void authorize() {
        instance.setDeviceId(2L);
        instance.setEnabled(true);
        instance.setVersion(0L);
        when(connectors.findByOwnerId(1L)).thenReturn(List.of(instance));
        when(connectors.findByOwnerIdAndDeviceId(1L, 2L)).thenReturn(Optional.of(instance));
    }

    @Test
    void replaceSnapshot() {
        var devices = mock(DeviceRepository.class);
        var caps = mock(DeviceCapabilityRepository.class);
        var service = new DeviceServiceImpl(null, devices, null, caps, null, null, connectors, access, Clock.systemUTC());
        var d = new DeviceEntity();
        d.setOwnerId(1L);
        d.setId(2L);
        d.setSessionId("current");
        d.setExpiresAt(Instant.now().plusSeconds(90));
        d.setLastSeen(Instant.now());
        when(devices.findLockedById(2L)).thenReturn(Optional.of(d));
        var rows = new ArrayList<DeviceCapabilityEntity>();
        when(caps.findByOwnerIdAndDeviceId(1L, 2L)).thenReturn(rows);
        when(caps.save(any())).thenAnswer(invocation -> {
            DeviceCapabilityEntity row = invocation.getArgument(0);
            rows.add(row);
            return row;
        });
        var snapshot = Map.<String,Object>of("capabilities", List.of("browser.tree@1", "browser.click@1", "other@2"));
        service.receive("current", 2, "CAPABILITIES_UPDATED", snapshot);
        assertEquals(3, rows.size());
        var tree = rows.getFirst();
        rows.getLast().setId(7L);
        when(caps.findByOwnerId(1L)).thenReturn(rows);
        when(devices.findByOwnerIdOrderById(1L)).thenReturn(List.of(d));
        var event = new InteractiveTools(1, () -> true, new ArrayList<>());
        new DeviceTools(devices, caps, Clock.systemUTC(), access).discover(event);
        assertEquals(3, event.callbacks().size());
        assertEquals("device_2_custom_7", event.callbacks().getLast().getToolDefinition().name());
        service.receive("current", 2, "CAPABILITIES_UPDATED", snapshot);
        service.receive("current", 2, "CAPABILITIES_UPDATED", Map.of("capabilities", List.of("browser.click@1")));
        assertFalse(tree.isDeclared());
        service.receive("current", 2, "CAPABILITIES_UPDATED", snapshot);
        assertTrue(tree.isDeclared());
        assertEquals(3, rows.size());
    }

    @Test
    void roundTrip() throws Exception {
        var devices = mock(DeviceRepository.class);
        var caps = mock(DeviceCapabilityRepository.class);
        var tools = new DeviceTools(devices, caps, Clock.systemUTC(), access);
        var scope = "browser.tree@1";
        var d = new DeviceEntity();
        d.setOwnerId(1L);
        d.setId(2L);
        d.setSessionId("current");
        d.setExpiresAt(Instant.now().plusSeconds(90));
        d.setLastSeen(Instant.now());
        var cap = new DeviceCapabilityEntity();
        cap.setDeviceId(2L);
        cap.setScope(scope);
        cap.setDeclared(true);
        when(devices.findByOwnerIdOrderById(1L)).thenReturn(List.of(d));
        when(caps.findByOwnerId(1L)).thenReturn(List.of(cap));
        when(caps.findByOwnerIdAndDeviceIdAndScope(1L, 2L, scope)).thenReturn(Optional.of(cap));
        var event = new InteractiveTools(1, () -> true, new ArrayList<>());
        var other = new InteractiveTools(9, () -> true, new ArrayList<>());
        tools.discover(other);
        assertTrue(other.callbacks().isEmpty());
        tools.discover(event);
        var callback = event.callbacks().getFirst();
        assertEquals("device_2_browser_tree_1", callback.getToolDefinition().name());
        assertThrows(IllegalArgumentException.class, () -> callback.call("{\"script\":1}"));

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var result = executor.submit(() -> callback.call("{}"));
            var command = awaitCommand(tools, d);
            assertEquals(scope, command.get("capability"));
            assertTrue(tools.poll(d).isEmpty());
            var reply = Map.<String,Object>of("callId", command.get("callId"), "status", "SUCCEEDED",
                    "output", Map.of("tree", "button"));
            tools.result(d, Map.of("callId", "unrelated"));
            d.setSessionId("old");
            assertThrows(TaskConflict.class, () -> tools.result(d, reply));
            d.setSessionId("current");
            // 回调只在事务提交后获得匹配的结果。
            TransactionSynchronizationManager.initSynchronization();
            try {
                tools.result(d, reply);
                assertFalse(result.isDone());
                TransactionSynchronizationManager.getSynchronizations().forEach(s -> s.afterCommit());
                assertTrue(result.get(1, TimeUnit.SECONDS).contains("button"));
            } finally {
                TransactionSynchronizationManager.clearSynchronization();
            }
            // 已生成的回调在下发前也必须检查最新声明。
            cap.setDeclared(false);
            var withdrawn = executor.submit(() -> callback.call("{}"));
            for (int i = 0; i < 100 && !withdrawn.isDone(); i++) {
                assertTrue(tools.poll(d).isEmpty());
                Thread.sleep(10);
            }
            assertTrue(withdrawn.get(1, TimeUnit.SECONDS).contains("UNAVAILABLE"));
            cap.setDeclared(true);
            instance.setEnabled(false);
            var disabled = new InteractiveTools(1, () -> true, new ArrayList<>());
            tools.discover(disabled);
            assertTrue(disabled.callbacks().isEmpty());
            instance.setEnabled(true);
            instance.setVersion(2L);
            assertThrows(TaskConflict.class, () -> callback.call("{}"));
        }
    }

    private Map<String,Object> awaitCommand(DeviceTools tools, DeviceEntity d) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            var command = tools.poll(d);
            if (!command.isEmpty()) return command;
            Thread.sleep(10);
        }
        throw new AssertionError("未收到设备命令");
    }
}
