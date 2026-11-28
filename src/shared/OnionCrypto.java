package shared;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;

/**
 * Hybrid onion encryption (RSA-OAEP + AES-256-GCM) and fixed-size padding
 * used by clients, mix nodes, and the bulletin board server.
 */
public final class OnionCrypto {
    public static final int PACKET_SIZE = 4096;
    public static final int REPLY_SIZE = 2048;

    public static final byte OP_ADD = 1;
    public static final byte OP_GET = 2;

    private static final int RSA_BITS = 2048;
    private static final int AES_KEY_BYTES = 32;
    private static final int GCM_IV_BYTES = 12;
    private static final int GCM_TAG_BITS = 128;

    private static final String RSA_CIPHER = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding";
    private static final String AES_CIPHER = "AES/GCM/NoPadding";
    private static final SecureRandom RANDOM = new SecureRandom();

    private OnionCrypto() {
    }

    public static KeyPair generateRsaKeyPair() {
        try {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(RSA_BITS, RANDOM);
            return gen.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to generate RSA keypair", e);
        }
    }

    public static PublicKey decodePublicKey(byte[] encoded) {
        try {
            return KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(encoded));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to decode RSA public key", e);
        }
    }

    public static SecretKey generateAesKey() {
        try {
            KeyGenerator gen = KeyGenerator.getInstance("AES");
            gen.init(AES_KEY_BYTES * 8, RANDOM);
            return gen.generateKey();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to generate AES key", e);
        }
    }

    /**
     * Hybrid-encrypts a plaintext payload for a node's RSA public key,
     * bundling a one-time AES replyKey inside the RSA block.
     * Format: [4-byte rsaLen][RSA(hopKey || replyKey)][AES-GCM(hopKey, plaintext)]
     */
    public static byte[] sealForNode(PublicKey nodeKey, SecretKey replyKey, byte[] plaintext) {
        try {
            SecretKey hopKey = generateAesKey();

            ByteBuffer keys = ByteBuffer.allocate(AES_KEY_BYTES * 2);
            keys.put(hopKey.getEncoded());
            keys.put(replyKey.getEncoded());

            Cipher rsa = Cipher.getInstance(RSA_CIPHER);
            rsa.init(Cipher.ENCRYPT_MODE, nodeKey);
            byte[] encryptedKeys = rsa.doFinal(keys.array());

            byte[] encryptedBody = encryptSymmetric(hopKey, plaintext);

            ByteBuffer out = ByteBuffer.allocate(Integer.BYTES + encryptedKeys.length + encryptedBody.length);
            out.putInt(encryptedKeys.length);
            out.put(encryptedKeys);
            out.put(encryptedBody);
            return out.array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Hybrid encryption failed", e);
        }
    }

    /**
     * Hybrid-decrypts a packet sealed with sealForNode.
     */
    public static UnsealedPacket unsealForNode(PrivateKey privateKey, byte[] sealed) {
        try {
            ByteBuffer in = ByteBuffer.wrap(sealed);
            int rsaLen = in.getInt();
            byte[] encryptedKeys = new byte[rsaLen];
            in.get(encryptedKeys);
            byte[] encryptedBody = new byte[in.remaining()];
            in.get(encryptedBody);

            Cipher rsa = Cipher.getInstance(RSA_CIPHER);
            rsa.init(Cipher.DECRYPT_MODE, privateKey);
            byte[] keyBytes = rsa.doFinal(encryptedKeys);

            SecretKey hopKey = new SecretKeySpec(keyBytes, 0, AES_KEY_BYTES, "AES");
            SecretKey replyKey = new SecretKeySpec(keyBytes, AES_KEY_BYTES, AES_KEY_BYTES, "AES");
            byte[] plaintext = decryptSymmetric(hopKey, encryptedBody);

            return new UnsealedPacket(replyKey, plaintext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Hybrid decryption failed", e);
        }
    }

    public static byte[] encryptSymmetric(SecretKey key, byte[] plaintext) {
        try {
            byte[] iv = new byte[GCM_IV_BYTES];
            RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(AES_CIPHER);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            byte[] ciphertext = cipher.doFinal(plaintext);

            ByteBuffer out = ByteBuffer.allocate(iv.length + ciphertext.length);
            out.put(iv);
            out.put(ciphertext);
            return out.array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Symmetric encryption failed", e);
        }
    }

    public static byte[] decryptSymmetric(SecretKey key, byte[] encrypted) {
        try {
            byte[] iv = Arrays.copyOfRange(encrypted, 0, GCM_IV_BYTES);
            byte[] ciphertext = Arrays.copyOfRange(encrypted, GCM_IV_BYTES, encrypted.length);

            Cipher cipher = Cipher.getInstance(AES_CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(GCM_TAG_BITS, iv));
            return cipher.doFinal(ciphertext);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Symmetric decryption failed", e);
        }
    }

    /**
     * Pads data to an exact targetSize with random trailing bytes.
     * Format: [4-byte dataLen][data][random padding]
     */
    public static byte[] pad(byte[] data, int targetSize) {
        if (Integer.BYTES + data.length > targetSize) {
            throw new IllegalArgumentException(
                    "Payload too large for fixed packet size (" + data.length + " > " + (targetSize - Integer.BYTES) + ")");
        }
        byte[] padded = new byte[targetSize];
        RANDOM.nextBytes(padded);
        ByteBuffer buf = ByteBuffer.wrap(padded);
        buf.putInt(data.length);
        buf.put(data);
        return padded;
    }

    public static byte[] unpad(byte[] padded) {
        ByteBuffer buf = ByteBuffer.wrap(padded);
        int len = buf.getInt();
        return Arrays.copyOfRange(padded, Integer.BYTES, Integer.BYTES + len);
    }

    // --- Mix layer header encoding ---

    public static byte[] encodeMixLayer(String nextHost, int nextPort, boolean isServer, byte[] innerPacket) {
        byte[] hostBytes = nextHost.getBytes(StandardCharsets.UTF_8);
        ByteBuffer buf = ByteBuffer.allocate(1 + Integer.BYTES + hostBytes.length + Integer.BYTES + innerPacket.length);
        buf.put((byte) (isServer ? 1 : 0));
        buf.putInt(hostBytes.length);
        buf.put(hostBytes);
        buf.putInt(nextPort);
        buf.put(innerPacket);
        return buf.array();
    }

    public static MixLayer decodeMixLayer(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data);
        boolean isServer = buf.get() == 1;
        int hostLen = buf.getInt();
        byte[] hostBytes = new byte[hostLen];
        buf.get(hostBytes);
        int nextPort = buf.getInt();
        byte[] inner = new byte[buf.remaining()];
        buf.get(inner);
        return new MixLayer(new String(hostBytes, StandardCharsets.UTF_8), nextPort, isServer, inner);
    }

    // --- BulletinBoard request/reply encoding (inside the innermost server layer) ---

    public static byte[] encodeAddRequest(int index, byte[] value, byte[] hashedTag) {
        ByteBuffer buf = ByteBuffer.allocate(1 + Integer.BYTES * 3 + value.length + hashedTag.length);
        buf.put(OP_ADD);
        buf.putInt(index);
        buf.putInt(value.length);
        buf.put(value);
        buf.putInt(hashedTag.length);
        buf.put(hashedTag);
        return buf.array();
    }

    public static byte[] encodeGetRequest(int index, byte[] tagPreimage) {
        ByteBuffer buf = ByteBuffer.allocate(1 + Integer.BYTES * 2 + tagPreimage.length);
        buf.put(OP_GET);
        buf.putInt(index);
        buf.putInt(tagPreimage.length);
        buf.put(tagPreimage);
        return buf.array();
    }

    public static byte[] encodeReply(byte[] value) {
        if (value == null) {
            return new byte[]{0};
        }
        ByteBuffer buf = ByteBuffer.allocate(1 + value.length);
        buf.put((byte) 1);
        buf.put(value);
        return buf.array();
    }

    public static byte[] decodeReply(byte[] reply) {
        if (reply == null || reply.length == 0 || reply[0] == 0) {
            return null;
        }
        return Arrays.copyOfRange(reply, 1, reply.length);
    }

    public record UnsealedPacket(SecretKey replyKey, byte[] plaintext) {
    }

    public record MixLayer(String nextHost, int nextPort, boolean isServer, byte[] innerPacket) {
    }
}
