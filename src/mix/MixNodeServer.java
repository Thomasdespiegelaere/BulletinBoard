package mix;

import shared.EncryptedBulletinBoard;
import shared.MixNode;
import shared.OnionCrypto;

import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.rmi.server.UnicastRemoteObject;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Continuous-time Poisson mix node (Loopix/Nym style).
 *
 * Each incoming onion packet is decrypted by one layer, held for an independent
 * exponentially distributed delay, forwarded to the next hop, and its reply is
 * re-encrypted with the hop's one-time reply key and delayed again.
 */
public class MixNodeServer extends UnicastRemoteObject implements MixNode {
    public static final String MIX_SERVICE_NAME = "MixNode";
    public static final String BOARD_SERVICE_NAME = "BulletinBoard";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final String name;
    private final long meanDelayMs;
    private final KeyPair keyPair;
    private final Map<String, MixNode> mixCache = new ConcurrentHashMap<>();
    private final Map<String, EncryptedBulletinBoard> boardCache = new ConcurrentHashMap<>();

    public MixNodeServer(String name, long meanDelayMs, int objectPort) throws RemoteException {
        super(objectPort);
        this.name = name;
        this.meanDelayMs = meanDelayMs;
        this.keyPair = OnionCrypto.generateRsaKeyPair();
    }

    @Override
    public byte[] forward(byte[] paddedOnionPacket) throws RemoteException {
        // Unpad and strip this mix node's onion layer
        byte[] rawPacket = OnionCrypto.unpad(paddedOnionPacket);
        OnionCrypto.UnsealedPacket unsealed = OnionCrypto.unsealForNode(keyPair.getPrivate(), rawPacket);
        OnionCrypto.MixLayer layer = OnionCrypto.decodeMixLayer(unsealed.plaintext());

        // Apply independent Poisson delay on the forward path
        long forwardDelay = samplePoissonDelay();
        System.out.printf("[%s] Forward -> %s:%d (%s) after %dms%n",
                name, layer.nextHost(), layer.nextPort(),
                layer.isServer() ? "server" : "mix", forwardDelay);
        sleepQuietly(forwardDelay);

        // Re-pad inner packet to fixed PACKET_SIZE and forward to next hop
        byte[] nextPacket = OnionCrypto.pad(layer.innerPacket(), OnionCrypto.PACKET_SIZE);
        byte[] paddedReply;
        if (layer.isServer()) {
            EncryptedBulletinBoard board = lookupBoard(layer.nextHost(), layer.nextPort());
            paddedReply = board.handleEncryptedRequest(nextPacket);
        } else {
            MixNode nextMix = lookupMix(layer.nextHost(), layer.nextPort());
            paddedReply = nextMix.forward(nextPacket);
        }

        // Encrypt reply with this hop's one-time reply key and re-pad to REPLY_SIZE
        byte[] rawReply = OnionCrypto.unpad(paddedReply);
        byte[] encryptedReply = OnionCrypto.encryptSymmetric(unsealed.replyKey(), rawReply);
        byte[] nextPaddedReply = OnionCrypto.pad(encryptedReply, OnionCrypto.REPLY_SIZE);

        // Apply independent Poisson delay on the return path
        sleepQuietly(samplePoissonDelay());
        return nextPaddedReply;
    }

    @Override
    public byte[] getPublicKey() throws RemoteException {
        return keyPair.getPublic().getEncoded();
    }

    private MixNode lookupMix(String host, int port) throws RemoteException {
        String key = host + ":" + port;
        MixNode cached = mixCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Registry registry = LocateRegistry.getRegistry(host, port);
            MixNode stub = (MixNode) registry.lookup(MIX_SERVICE_NAME);
            mixCache.put(key, stub);
            return stub;
        } catch (Exception e) {
            throw new RemoteException("Failed to lookup next mix node at " + key, e);
        }
    }

    private EncryptedBulletinBoard lookupBoard(String host, int port) throws RemoteException {
        String key = host + ":" + port;
        EncryptedBulletinBoard cached = boardCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            Registry registry = LocateRegistry.getRegistry(host, port);
            EncryptedBulletinBoard stub = (EncryptedBulletinBoard) registry.lookup(BOARD_SERVICE_NAME);
            boardCache.put(key, stub);
            return stub;
        } catch (Exception e) {
            throw new RemoteException("Failed to lookup bulletin board at " + key, e);
        }
    }

    private long samplePoissonDelay() {
        if (meanDelayMs <= 0) {
            return 0;
        }
        // Exponential distribution with mean = meanDelayMs
        double u = Math.max(1e-9, 1.0 - RANDOM.nextDouble());
        return Math.round(-meanDelayMs * Math.log(u));
    }

    private static void sleepQuietly(long millis) {
        if (millis <= 0) {
            return;
        }
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
