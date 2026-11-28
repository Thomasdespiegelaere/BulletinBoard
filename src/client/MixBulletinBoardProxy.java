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
 * call through a random path of Poisson mix nodes.
 *
 * Because it implements shared.BulletinBoard, ProtocolClient requires zero changes.
 */
public class MixBulletinBoardProxy implements BulletinBoard {
    private static final String BOARD_SERVICE_NAME = "BulletinBoard";
    private static final String MIX_SERVICE_NAME = "MixNode";
    private static final int DEFAULT_HOPS = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final String serverHost;
    private final int serverPort;
    private final int boardSize;
    private final PublicKey serverPublicKey;
    private final List<MixEntry> mixNodes;
    private final int hopCount;

    private record MixEntry(String host, int port, MixNode stub, PublicKey publicKey) {
    }

    public MixBulletinBoardProxy(String serverHost, int serverPort, String mixNodesCsv) throws Exception {
        this(serverHost, serverPort, mixNodesCsv, DEFAULT_HOPS);
    }

    public MixBulletinBoardProxy(String serverHost, int serverPort, String mixNodesCsv, int hopCount) throws Exception {
        this.serverHost = serverHost;
        this.serverPort = serverPort;

        Registry serverReg = LocateRegistry.getRegistry(serverHost, serverPort);
        BulletinBoard boardStub = (BulletinBoard) serverReg.lookup(BOARD_SERVICE_NAME);
        EncryptedBulletinBoard encStub = (EncryptedBulletinBoard) serverReg.lookup(BOARD_SERVICE_NAME);
        this.boardSize = boardStub.getBoardSize();
        this.serverPublicKey = OnionCrypto.decodePublicKey(encStub.getPublicKey());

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
        byte[] request = OnionCrypto.encodeAddRequest(index, value, hashedTag);
        sendThroughMix(request);
    }

    @Override
    public byte[] get(int index, byte[] tagPreimage) throws RemoteException {
        byte[] request = OnionCrypto.encodeGetRequest(index, tagPreimage);
        byte[] rawReply = sendThroughMix(request);
        return OnionCrypto.decodeReply(rawReply);
    }

    @Override
    public int getBoardSize() throws RemoteException {
        return boardSize;
    }

    private byte[] sendThroughMix(byte[] serverRequest) throws RemoteException {
        // Pick a random path of distinct mix nodes
        List<MixEntry> path = new ArrayList<>(mixNodes);
        Collections.shuffle(path, RANDOM);
        path = path.subList(0, hopCount);

        // Generate one-time reply keys for the server and each mix hop
        SecretKey serverReplyKey = OnionCrypto.generateAesKey();
        SecretKey[] hopReplyKeys = new SecretKey[hopCount];
        for (int i = 0; i < hopCount; i++) {
            hopReplyKeys[i] = OnionCrypto.generateAesKey();
        }

        // Wrap onion from innermost (server) to outermost (first mix)
        byte[] packet = OnionCrypto.sealForNode(serverPublicKey, serverReplyKey, serverRequest);
        String nextHost = serverHost;
        int nextPort = serverPort;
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
