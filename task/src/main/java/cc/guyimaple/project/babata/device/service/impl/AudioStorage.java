package cc.guyimaple.project.babata.device.service.impl;

import cc.guyimaple.project.babata.device.domain.entity.ArtifactEntity;
import cc.guyimaple.project.babata.domain.task.TaskConflict;
import io.minio.*;
import io.minio.Http.Method;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** 私有桶中暂存分片，校验后复制到设备永远无权写入的成品键。 */
@Component
class AudioStorage {
    static final int PART = 4 * 1024 * 1024;
    @Value("${babata.audio.endpoint:}") private String endpoint;
    @Value("${babata.audio.access:}") private String access;
    @Value("${babata.audio.secret:}") private String secret;
    @Value("${babata.audio.bucket:babata}") private String bucket;

    MinioClient client() {
        if (endpoint.isBlank() || access.isBlank() || secret.isBlank()) throw new TaskConflict();
        return MinioClient.builder().endpoint(endpoint).credentials(access,secret).build();
    }

    private String prefix(ArtifactEntity a) { return "pending/" + a.getObjectKey() + "/"; }

    private String sign(MinioClient client, String key, Method method) throws Exception {
        return client.getPresignedObjectUrl(GetPresignedObjectUrlArgs.builder().bucket(bucket)
                .object(key).method(method).expiry(300).build());
    }

    String download(ArtifactEntity a) throws Exception {
        try (var client = client()) { return sign(client,a.getObjectKey(),Method.GET); }
    }

    Map<String,String> missing(ArtifactEntity a) throws Exception {
        var urls = new LinkedHashMap<String,String>();
        try (var client = client()) {
            var present = new HashMap<String,Long>();
            for (var item : client.listObjects(ListObjectsArgs.builder().bucket(bucket).prefix(prefix(a)).build())) {
                var part = item.get();
                present.put(part.objectName(),part.size());
            }
            for (int i=0; i*(long)PART<a.getSizeBytes(); i++) {
                String key = prefix(a)+i;
                if (!Objects.equals(present.get(key),Math.min(PART,a.getSizeBytes()-i*(long)PART)))
                    urls.put(Integer.toString(i),sign(client,key,Method.PUT));
            }
        }
        return urls;
    }

    void assemble(ArtifactEntity a) throws Exception {
        var file = Files.createTempFile("meeting-", ".wav");
        try (var client = client()) {
            var digest = MessageDigest.getInstance("SHA-256");
            // 每次只读一个有界分片，旧签名重写暂存区不会改变成品。
            try (var out = new DigestOutputStream(Files.newOutputStream(file),digest)) {
                for (int i=0; i*(long)PART<a.getSizeBytes(); i++) {
                    int size = (int)Math.min(PART,a.getSizeBytes()-i*(long)PART);
                    try (var in = client.getObject(GetObjectArgs.builder().bucket(bucket).object(prefix(a)+i).build())) {
                        byte[] data = in.readNBytes(size+1);
                        if (data.length != size) throw new TaskConflict();
                        out.write(data);
                    }
                }
            }
            if (!HexFormat.of().formatHex(digest.digest()).equals(a.getSha256())) {
                // 仅靠长度无法定位损坏的分片，清空暂存区后重新申请上传。
                clean(a);
                throw new TaskConflict();
            }
            try (var in = Files.newInputStream(file)) {
                client.putObject(PutObjectArgs.builder().bucket(bucket).object(a.getObjectKey())
                        .contentType(a.getMimeType()).stream(in,a.getSizeBytes(),-1L).build());
            }
        } finally { Files.deleteIfExists(file); }
    }

    byte[] range(ArtifactEntity a, long offset, long size) throws Exception {
        try (var client = client(); var in = client.getObject(GetObjectArgs.builder().bucket(bucket)
                .object(a.getObjectKey()).offset(offset).length(size).build())) {
            byte[] result = in.readNBytes(Math.toIntExact(size));
            if (result.length != size) throw new TaskConflict();
            return result;
        }
    }

    void clean(ArtifactEntity a) throws Exception {
        try (var client = client()) {
            for (var item : client.listObjects(ListObjectsArgs.builder().bucket(bucket).prefix(prefix(a)).build()))
                client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(item.get().objectName()).build());
            if (!"READY".equals(a.getStatus()))
                client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(a.getObjectKey()).build());
        }
    }
}
