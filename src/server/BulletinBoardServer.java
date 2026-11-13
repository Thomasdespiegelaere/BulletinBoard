package server;

import shared.BulletinBoard;

import java.rmi.RemoteException;
import java.rmi.server.UnicastRemoteObject;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;

/**
 * Implementation of the Public Bulletin Board server (Section 5.1).
 *
 * The server is "honest but curious": it stores opaque encrypted payloads
 * indexed by hashed tags and cannot link reads/writes to users or read contents.
 */
public class BulletinBoardServer extends UnicastRemoteObject implements BulletinBoard {
    private static final String HASH_ALGORITHM = "SHA-256";

    private final int boardSize;
    private final List<List<CellEntry>> cells;

    private static final class CellEntry {
        final byte[] value;
        final byte[] hashedTag;

        CellEntry(byte[] value, byte[] hashedTag) {
            this.value = value;
            this.hashedTag = hashedTag;
        }
    }

    public BulletinBoardServer(int boardSize) throws RemoteException {
        super();
        if (boardSize <= 0) {
            throw new IllegalArgumentException("Board size must be positive");
        }
        this.boardSize = boardSize;
        this.cells = new ArrayList<>(boardSize);
        for (int i = 0; i < boardSize; i++) {
            this.cells.add(new ArrayList<>());
        }
    }

    @Override
    public void add(int index, byte[] value, byte[] hashedTag) throws RemoteException {
        if (value == null || hashedTag == null) {
            throw new IllegalArgumentException("Value and hashedTag must not be null");
        }

        int cellIndex = Math.floorMod(index, boardSize);
        List<CellEntry> cell = cells.get(cellIndex);

        synchronized (cell) {
            // Preserve set semantics: B[i] := B[i] U {<v, t>}
            for (CellEntry existing : cell) {
                if (Arrays.equals(existing.value, value)
                        && MessageDigest.isEqual(existing.hashedTag, hashedTag)) {
                    return;
                }
            }
            cell.add(new CellEntry(value.clone(), hashedTag.clone()));
            System.out.printf("[Server] ADD cell=%d tag=%s... (cell entries=%d)%n",
                    cellIndex, shortHex(hashedTag), cell.size());
        }
    }

    @Override
    public byte[] get(int index, byte[] tagPreimage) throws RemoteException {
        if (tagPreimage == null) {
            return null;
        }

        int cellIndex = Math.floorMod(index, boardSize);
        byte[] expectedTag = hash(tagPreimage);
        List<CellEntry> cell = cells.get(cellIndex);

        synchronized (cell) {
            Iterator<CellEntry> it = cell.iterator();
            while (it.hasNext()) {
                CellEntry entry = it.next();
                if (MessageDigest.isEqual(entry.hashedTag, expectedTag)) {
                    it.remove();
                    System.out.printf("[Server] GET cell=%d tag=%s... -> HIT (remaining=%d)%n",
                            cellIndex, shortHex(expectedTag), cell.size());
                    return entry.value.clone();
                }
            }
            System.out.printf("[Server] GET cell=%d tag=%s... -> MISS%n",
                    cellIndex, shortHex(expectedTag));
            return null;
        }
    }

    @Override
    public int getBoardSize() throws RemoteException {
        return boardSize;
    }

    /**
     * Public cryptographic hash function B(.) : T -> T using JCA SHA-256.
     */
    private static byte[] hash(byte[] input) {
        try {
            MessageDigest digest = MessageDigest.getInstance(HASH_ALGORITHM);
            return digest.digest(input);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Missing hash algorithm: " + HASH_ALGORITHM, e);
        }
    }

    private static String shortHex(byte[] bytes) {
        int len = Math.min(4, bytes.length);
        return HexFormat.of().formatHex(bytes, 0, len);
    }
}
