package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Remote RMI interface for the Public Bulletin Board (Section 5.1 of the paper).
 *
 * The bulletin board is an array B[0..n-1] of cells, where each cell holds a set
 * of <value, hashedTag> pairs.
 */
public interface BulletinBoard extends Remote {

    /**
     * Adds a value, hashedTag pair to cell B[index mod n].
     * @param index     Cell index (taken modulo board size n)
     * @param value     Encrypted message payload u
     * @param hashedTag Cryptographic hash B(tag) of the tag preimage
     */
    void add(int index, byte[] value, byte[] hashedTag) throws RemoteException;

    /**
     * Looks up t = B(tagPreimage) in cell B[index mod n].
     * If a matching value, t pair exists, removes it from the cell and returns value.
     * Otherwise returns null (representing bottom) and leaves the cell unchanged.
     * @param index       Cell index (taken modulo board size n)
     * @param tagPreimage Preimage b such that B(b) matches the stored tag
     * @return The stored value v, or null if no matching pair is found
     */
    byte[] get(int index, byte[] tagPreimage) throws RemoteException;

    /**
     * Returns the number of cells n in the bulletin board.
     */
    int getBoardSize() throws RemoteException;
}
