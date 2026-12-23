package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.*;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import java.net.http.*;
import java.nio.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 拦截外部 HTTP 请求，验证真实适配器分段、权限和丢回执边界。 */
class MeetingProviderTest {
    private final HttpClient http = mock(HttpClient.class);
    private final AudioStorage storage = mock(AudioStorage.class);
    private final MeetingProvider provider = new MeetingProvider(storage,JsonMapper.builder().build());

    private MeetingRecordEntity fixture() {
        ReflectionTestUtils.setField(provider,"http",http);
        for (var entry : Map.of("owner","21","targets","targetA","appId","app","secret","fixture",
                "asr","https://asr.invalid/jobs","asrKey","fixture","chat","https://model.invalid","model","v1").entrySet())
            ReflectionTestUtils.setField(provider,entry.getKey(),entry.getValue());
        var m = new MeetingRecordEntity();
        m.setId(7L);
        m.setOwnerId(21L);
        m.setTarget("targetA");
        m.setLive(true);
        return m;
    }

    private HttpResponse<String> reply(String body) {
        HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn(body);
        return response;
    }

    @Test
    void recoverOneWindowAndKeepOriginalJob() throws Exception {
        var m = fixture();
        var a = new ArtifactEntity();
        a.setId(31L);
        a.setSizeBytes(9600046L);
        var h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).putInt(24,16000)
                .putShort(22,(short)1).putShort(34,(short)16).array();
        when(storage.range(a,0,44)).thenReturn(h);
        when(storage.range(a,44,9600000)).thenReturn(new byte[9600000]);
        when(storage.range(a,9600044,2)).thenReturn(new byte[2]);
        var accepted = reply("{\"jobId\":\"a1\"}");
        var done = reply("{\"text\":\"计划复核\"}");
        when(http.send(any(),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(accepted).thenThrow(new java.net.http.HttpTimeoutException("test")).thenReturn(done,done);
        provider.transcribe(m,a);
        assertThrows(HttpTimeoutException.class,()->provider.transcribe(m,a));
        assertEquals("a1",m.getOperation());
        provider.transcribe(m,a);
        provider.transcribe(m,a);
        assertEquals(2,m.getSegments().size());
        assertEquals(300000,m.getSegments().getLast().get("startMs"));
        assertEquals("NOTES",m.getPhase());
        verify(storage,times(1)).range(a,44,9600000);
        verify(http,times(2)).send(argThat(r->r.method().equals("GET") && r.uri().getPath().equals("/jobs/a1")),any());
    }

    @Test
    void lostReceiptRequiresReadbackAndOriginalTarget() throws Exception {
        var m = fixture();
        m.setSegments(List.of(Map.of("text","复核报告")));
        m.setNotes("""
                {"title":"会议","summary":"复核报告","decisions":[],"actionItems":[],"openQuestions":[],"evidenceSegments":[1]}
                """);
        m.setBusinessKey(provider.key(m));
        m.setTarget("other");
        assertThrows(TaskConflict.class,()->provider.publish(m));
        verifyNoInteractions(http);
        m.setTarget("targetA");
        var token = reply("{\"code\":0,\"tenant_access_token\":\"test\"}");
        var denied = reply("{\"code\":99991672}");
        var created = reply("{\"code\":0,\"data\":{\"document\":{\"document_id\":\"doc123\"}}}");
        var content = reply(JsonMapper.builder().build().writeValueAsString(Map.of("code",0,"data",Map.of("content",provider.render(m)))));
        when(http.send(any(),org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenReturn(token,denied,token,created).thenThrow(new HttpTimeoutException("lost"))
                .thenReturn(token,content);
        assertThrows(TaskConflict.class,()->provider.publish(m));
        assertNull(m.getDocumentId());
        assertThrows(HttpTimeoutException.class,()->provider.publish(m));
        assertNull(m.getUrl());
        assertThrows(TaskConflict.class,()->provider.confirm(m,"other123"));
        provider.confirm(m,"doc123");
        assertEquals("PUBLISHED",m.getPhase());
        verify(http,times(1)).send(argThat(r->r.uri().getPath().endsWith("/children")),any());
    }
}
