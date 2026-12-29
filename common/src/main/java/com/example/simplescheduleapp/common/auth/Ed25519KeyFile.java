package com.example.simplescheduleapp.common.auth;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PEM 파일에서 Ed25519 키를 읽는다. 읽지 못하면 기동을 막는다. 오류 메시지에는 경로만 남기고 내용은 남기지 않는다.
 */
final class Ed25519KeyFile {

    private static final String ALGORITHM = "Ed25519";

    private Ed25519KeyFile() {
    }

    static PrivateKey readPrivateKey(String path) {
        List<byte[]> blocks = readBlocks(path, "PRIVATE KEY");
        if (blocks.size() != 1) {
            throw new IllegalStateException("서명 키 파일에는 PRIVATE KEY 블록이 하나여야 한다: " + path);
        }
        try {
            return KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(blocks.getFirst()));
        } catch (GeneralSecurityException e) {
            // 원인 예외는 붙이지 않는다. JDK의 메시지가 키 내용을 담지 않는다고 보장할 수 없다.
            throw new IllegalStateException("서명 키가 Ed25519 개인키가 아니다: " + path);
        }
    }

    /** 키 id를 이름으로 한 공개키 목록. 파일에 적힌 순서를 지킨다. */
    static Map<String, PublicKey> readPublicKeys(String path) {
        Map<String, PublicKey> keys = new LinkedHashMap<>();
        for (byte[] block : readBlocks(path, "PUBLIC KEY")) {
            try {
                PublicKey key = KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(block));
                keys.put(keyId(key), key);
            } catch (GeneralSecurityException e) {
                throw new IllegalStateException("검증 키가 Ed25519 공개키가 아니다: " + path, e);
            }
        }
        if (keys.isEmpty()) {
            throw new IllegalStateException("검증 키 파일에 PUBLIC KEY 블록이 없다: " + path);
        }
        return keys;
    }

    /**
     * 토큰 헤더의 {@code kid}. 공개키(DER)의 SHA-256이라 따로 설정하지 않아도 채팅 서버와 값이 같다.
     */
    static String keyId(PublicKey key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getEncoded());
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<byte[]> readBlocks(String path, String type) {
        String pem;
        try {
            pem = Files.readString(Path.of(path));
        } catch (IOException e) {
            throw new IllegalStateException("토큰 키 파일을 읽지 못했다: " + path, e);
        }
        Matcher matcher = Pattern.compile("-----BEGIN " + type + "-----(.*?)-----END " + type + "-----", Pattern.DOTALL)
                .matcher(pem);
        List<byte[]> blocks = new ArrayList<>();
        while (matcher.find()) {
            try {
                blocks.add(Base64.getMimeDecoder().decode(matcher.group(1)));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("토큰 키 파일의 형식이 PEM이 아니다: " + path);
            }
        }
        return blocks;
    }
}
