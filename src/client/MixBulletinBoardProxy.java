package client;

import shared.BulletinBoard;
import shared.EncryptedBulletinBoard;
import shared.MixNode;
import shared.OnionCrypto;

import javax.crypto.SecretKey;
import java.rmi.RemoteException;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Client-side proxy implementing BulletinBoard by onion-routing every add/get
 * call through a random path of Poisson mix nodes to the appropriate server partition
 * Because it implements shared.BulletinBoard, ProtocolClient requires zero changes.
 */
public class MixBulletinBoardProxy implements BulletinBoard {
    private static final String BOARD_SERVICE_NAME = "BulletinBoard";
    private static final String MIX_SERVICE_NAME = "MixNode";
    private static final int DEFAULT_HOPS = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final List<ServerPartition> partitions;
    private final int totalBoardSize;
    private final List<MixEntry> mixNodes;
    private final int hopCount;

    private record ServerPartition(String host, int port, int startIndex, int size, PublicKey publicKey) {
    }

    private record MixEntry(String host, int port, MixNode stub, PublicKey publicKey) {
    }

    public MixBulletinBoardProxy(String serverHost, int serverPort, String mixNodesCsv) throws Exception {
        this(serverHost + ":" + serverPort, mixNodesCsv, DEFAULT_HOPS);
    }

    public MixBulletinBoardProxy(String serversCsv, String mixNodesCsv) throws Exception {
        this(serversCsv, mixNodesCsv, DEFAULT_HOPS);
    }

    public MixBulletinBoardProxy(String serversCsv, String mixNodesCsv, int hopCount) throws Exception {
        this.partitions = new ArrayList<>();
        int offset = 0;

        for (String entry : serversCsv.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] hostPort = trimmed.split(":");
            String host = hostPort[0];
            int port = Integer.parseInt(hostPort[1]);
            try {
                Registry serverReg = LocateRegistry.getRegistry(host, port);
                BulletinBoard boardStub = (BulletinBoard) serverReg.lookup(BOARD_SERVICE_NAME);
                EncryptedBulletinBoard encStub = (EncryptedBulletinBoard) serverReg.lookup(BOARD_SERVICE_NAME);
                int size = boardStub.getBoardSize();
                PublicKey pubKey = OnionCrypto.decodePublicKey(encStub.getPublicKey());
                partitions.add(new ServerPartition(host, port, offset, size, pubKey));
                offset += size;
            } catch (Exception e) {
                throw new RemoteException("Failed to connect to bulletin board partition at " + host + ":" + port, e);
            }
        }

        if (partitions.isEmpty()) {
            throw new IllegalArgumentException("At least one bulletin board server must be configured");
        }
        this.totalBoardSize = offset;

        this.mixNodes = new ArrayList<>();
        for (String entry : mixNodesCsv.split(",")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] hostPort = trimmed.split(":");
            String host = hostPort[0];
            int port = Integer.parseInt(hostPort[1]);
            try {
                Registry mixReg = LocateRegistry.getRegistry(host, port);
                MixNode stub = (MixNode) mixReg.lookup(MIX_SERVICE_NAME);
                PublicKey pubKey = OnionCrypto.decodePublicKey(stub.getPublicKey());
                mixNodes.add(new MixEntry(host, port, stub, pubKey));
            } catch (Exception e) {
                throw new RemoteException("Failed to connect to mix node at " + host + ":" + port, e);
            }
        }

        if (mixNodes.isEmpty()) {
            throw new IllegalArgumentException("At least one mix node must be configured");
        }
        this.hopCount = Math.min(hopCount, mixNodes.size());
    }

    @Override
    public void add(int index, byte[] value, byte[] hashedTag) throws RemoteException {
        int normalized = Math.floorMod(index, totalBoardSize);
        ServerPartition target = resolvePartition(normalized);
        int localIndex = normalized - target.startIndex();

        byte[] request = OnionCrypto.encodeAddRequest(localIndex, value, hashedTag);
        sendThroughMix(target, request);
    }

    @Override
    public byte[] get(int index, byte[] tagPreimage) throws RemoteException {
        int normalized = Math.floorMod(index, totalBoardSize);
        ServerPartition target = resolvePartition(normalized);
        int localIndex = normalized - target.startIndex();

        byte[] request = OnionCrypto.encodeGetRequest(localIndex, tagPreimage);
        byte[] rawReply = sendThroughMix(target, request);
        return OnionCrypto.decodeReply(rawReply);
    }

    @Override
    public int getBoardSize() throws RemoteException {
        return totalBoardSize;
    }

    private ServerPartition resolvePartition(int normalizedIndex) {
        for (ServerPartition p : partitions) {
            if (normalizedIndex >= p.startIndex() && normalizedIndex < p.startIndex() + p.size()) {
                return p;
            }
        }
        throw new IllegalStateException("No partition covers cell index " + normalizedIndex);
    }

    private byte[] sendThroughMix(ServerPartition target, byte[] serverRequest) throws RemoteException {
        // Pick a random path of distinct mix nodes
        List<MixEntry> path = new ArrayList<>(mixNodes);
        Collections.shuffle(path, RANDOM);
        path = path.subList(0, hopCount);

        // Generate one-time reply keys for the target partition server and each mix hop
        SecretKey serverReplyKey = OnionCrypto.generateAesKey();
        SecretKey[] hopReplyKeys = new SecretKey[hopCount];
        for (int i = 0; i < hopCount; i++) {
            hopReplyKeys[i] = OnionCrypto.generateAesKey();
        }

        // Wrap onion from innermost (target partition server) to outermost (first mix)
        byte[] packet = OnionCrypto.sealForNode(target.publicKey(), serverReplyKey, serverRequest);
        String nextHost = target.host();
        int nextPort = target.port();
        boolean isServer = true;

        for (int i = hopCount - 1; i >= 0; i--) {
            MixEntry hop = path.get(i);
            byte[] layerBody = OnionCrypto.encodeMixLayer(nextHost, nextPort, isServer, packet);
            packet = OnionCrypto.sealForNode(hop.publicKey(), hopReplyKeys[i], layerBody);
            nextHost = hop.host();
            nextPort = hop.port();
            isServer = false;
        }

        // Pad outermost packet to fixed PACKET_SIZE and send to the entry mix
        byte[] paddedPacket = OnionCrypto.pad(packet, OnionCrypto.PACKET_SIZE);
        byte[] paddedReply = path.get(0).stub().forward(paddedPacket);

        // Unwrap reply layers in forward order (entry mix -> ... -> exit mix -> server)
        byte[] reply = OnionCrypto.unpad(paddedReply);
        for (int i = 0; i < hopCount; i++) {
            reply = OnionCrypto.decryptSymmetric(hopReplyKeys[i], reply);
        }
        return OnionCrypto.decryptSymmetric(serverReplyKey, reply);
    }
}
