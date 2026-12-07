package client;

import shared.BulletinBoard;

import java.nio.charset.StandardCharsets;
import java.rmi.RemoteException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import javax.crypto.SecretKey;

/**
 * Implements the client-side send_AB(m) and receive_AB() protocols from Figure 2.
 */
public class ProtocolClient {
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final BulletinBoard board;

    public record ReceivedMessage(byte[] content, long timestamp, String groupId) {
        public String text() {
            return new String(content, StandardCharsets.UTF_8);
        }

        public boolean isGroupMessage() {
            return groupId != null && !groupId.isEmpty();
        }

        public String formattedTime() {
            return Instant.ofEpochMilli(timestamp)
                    .atZone(ZoneId.systemDefault())
                    .format(TIME_FORMAT);
        }
    }

    public ProtocolClient(BulletinBoard board) {
        this.board = board;
    }

    /**
     * Executes send_AB(m) from Figure 2:
     *   idx' <-_R {0, ..., n - 1}
     *   tag' <-_R T
     *   u := {[ m || idx' || tag' ]}_AB
     *   add(idx_AB, u, B(tag_AB))
     *   (idx_AB, tag_AB) := (idx', tag')
     *   K_AB := KDF(K_AB)
     */
    public void send(ChannelState state, String message) throws RemoteException {
        send(state, message, "", System.currentTimeMillis());
    }

    public void send(ChannelState state, String message, String groupId) throws RemoteException {
        send(state, message, groupId, System.currentTimeMillis());
    }

    public void send(ChannelState state, String message, String groupId, long timestamp) throws RemoteException {
        send(state, message.getBytes(StandardCharsets.UTF_8), groupId, timestamp);
    }

    public void send(ChannelState state, byte[] message, String groupId) throws RemoteException {
        send(state, message, groupId, System.currentTimeMillis());
    }

    public void send(ChannelState state, byte[] message, String groupId, long timestamp) throws RemoteException {
        int boardSize = board.getBoardSize();

        int nextIndex = CryptoUtils.randomIndex(boardSize);
        byte[] nextTag = CryptoUtils.randomTag();

        byte[] payload = CryptoUtils.packPayload(message, nextIndex, nextTag, timestamp, groupId);
        byte[] ciphertext = CryptoUtils.encrypt(state.getKey(), payload);
        byte[] hashedTag = CryptoUtils.hash(state.getTag());

        board.add(state.getIndex(), ciphertext, hashedTag);

        SecretKey nextKey = CryptoUtils.kdf(state.getKey());
        state.advance(nextKey, nextIndex, nextTag);
    }

    /**
     * Executes receive_AB() from Figure 2:
     *   u := get(idx_AB, tag_AB)
     *   if u != null AND (m || idx' || tag') := open_AB(u) is successful
     *   then (idx_AB, tag_AB) := (idx', tag')
     *        K_AB := KDF(K_AB)
     *        return m
     *   else return null
     */
    public ReceivedMessage receive(ChannelState state) throws RemoteException {
        byte[] ciphertext = board.get(state.getIndex(), state.getTag());
        if (ciphertext == null) {
            return null;
        }

        byte[] payloadBytes = CryptoUtils.decrypt(state.getKey(), ciphertext);
        if (payloadBytes == null) {
            return null;
        }

        CryptoUtils.Payload payload = CryptoUtils.unpackPayload(payloadBytes);
        if (payload == null) {
            return null;
        }

        SecretKey nextKey = CryptoUtils.kdf(state.getKey());
        state.advance(nextKey, payload.nextIndex(), payload.nextTag());
        return new ReceivedMessage(payload.message(), payload.timestamp(), payload.groupId());
    }
}
