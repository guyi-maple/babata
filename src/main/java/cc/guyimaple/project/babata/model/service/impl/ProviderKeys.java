package cc.guyimaple.project.babata.model.service.impl;

import cc.guyimaple.project.babata.common.exception.ModelKeyUnavailable;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import static java.nio.charset.StandardCharsets.UTF_8;

/** 使用独立的部署主密钥保护提供方凭据，绑定账户与目标地址。 */
final class ProviderKeys {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int NONCE_SIZE = 12;
    private final SecretKeySpec key;

    ProviderKeys(String encoded) {
        // 未配置主密钥时允许启动其他功能，但禁止明文回退。
        byte[] bytes = Base64.getDecoder().decode(encoded);
        if (bytes.length != 0 && bytes.length != 32) {
            throw new IllegalStateException("babata.models.encryption-key must decode to 32 bytes");
        }
        key = bytes.length == 0 ? null : new SecretKeySpec(bytes, "AES");
    }

    String encrypt(Long owner, String url, String value) {
        // 每次写入生成独立随机数，按随机数、密文、认证标签的顺序存储。
        byte[] nonce = new byte[NONCE_SIZE];
        RANDOM.nextBytes(nonce);
        byte[] encrypted = process(Cipher.ENCRYPT_MODE, owner, url, nonce, value.getBytes(UTF_8));
        return Base64.getEncoder().encodeToString(ByteBuffer.allocate(NONCE_SIZE + encrypted.length)
                .put(nonce).put(encrypted).array());
    }

    String decrypt(Long owner, String url, String value) {
        var data = ByteBuffer.wrap(Base64.getDecoder().decode(value));
        byte[] nonce = new byte[NONCE_SIZE];
        data.get(nonce);
        byte[] encrypted = new byte[data.remaining()];
        data.get(encrypted);
        return new String(process(Cipher.DECRYPT_MODE, owner, url, nonce, encrypted), UTF_8);
    }

    private byte[] process(int mode, Long owner, String url, byte[] nonce, byte[] input) {
        if (key == null) throw new ModelKeyUnavailable();
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD((owner + ":" + url).getBytes(UTF_8));
            return cipher.doFinal(input);
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("Cannot process provider key", failure);
        }
    }
}
