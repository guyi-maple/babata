package cc.guyimaple.project.babata.capability.provider;

import cc.guyimaple.project.babata.capability.domain.dto.ProviderCall;
import cc.guyimaple.project.babata.capability.domain.dto.ProviderReceipt;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import lombok.RequiredArgsConstructor;
import tools.jackson.databind.json.JsonMapper;

/** 目录协议适配器，以原子请求文件和校验清单衔接单独部署的异步进程。 */
@RequiredArgsConstructor
public final class FileJobProvider {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final Path root;
    private final Map<String,String> contract;

    /** 只允许服务端配置的文件名及以操作标识命名的独立目录。 */
    public Path asset(String operation,boolean report) {
        var name = report ? "qa.json" : contract.get("file");
        if (name==null || !name.matches("[a-zA-Z0-9_-]+[.][a-zA-Z0-9]+")) throw new IllegalArgumentException();
        return root.resolve(UUID.fromString(operation).toString()).resolve(name);
    }

    /** 首次写入后只查原作业。外部进程看不到数据库凭据、账户信息和路径参数。 */
    public ProviderReceipt poll(ProviderCall call,Map<String,Object> args) throws IOException {
        var key = call.operationKey();
        if (!Instant.now().isBefore(call.deadline())) return new ProviderReceipt("FAILED",key,null);
        var output = asset(key,false);
        var folder = output.getParent();
        Files.createDirectories(folder);
        var request = folder.resolve("request.json");
        if (!Files.exists(request)) {
            var input = new HashMap<>(args);
            input.put("template",call.ref());
            input.put("deadline",call.deadline().getEpochSecond());
            Files.writeString(folder.resolve("request.tmp"),JSON.writeValueAsString(input));
            Files.move(folder.resolve("request.tmp"),request,StandardCopyOption.ATOMIC_MOVE);
        }
        var result = folder.resolve("result.json");
        if (!Files.exists(result)) return new ProviderReceipt("ACCEPTED",key,null);
        var report = asset(key,true);
        if (!regular(result,8192) || !regular(report,65536) || !regular(output,67108864))
            return new ProviderReceipt("FAILED",key,null);
        var manifest = JSON.readTree(Files.readString(result));
        var qa = JSON.readTree(Files.readString(report));
        String digest = checksum(output);
        if (!manifest.path("ok").asBoolean(false) || !digest.equals(manifest.path("sha256").asString(""))
                || !digest.equals(qa.path("sha256").asString("")) || Files.size(output)!=qa.path("bytes").asLong(-1))
            return new ProviderReceipt("FAILED",key,null);
        var item = Map.of("ref",key,"mediaType",contract.get("produces"),"bytes",Files.size(output),"sha256",digest);
        return new ProviderReceipt("SUCCEEDED",key,JSON.valueToTree(Map.of("assets",List.of(item))));
    }

    private boolean regular(Path file,long limit) throws IOException {
        return Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && Files.size(file)>0 && Files.size(file)<=limit;
    }

    private String checksum(Path file) throws IOException {
        try (var stream = Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS)) {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[65536];
            for (int n; (n=stream.read(buffer))!=-1;) digest.update(buffer,0,n);
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

}
