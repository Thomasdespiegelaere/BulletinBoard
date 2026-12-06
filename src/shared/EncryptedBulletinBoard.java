package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Remote RMI interface allowing the exit mix node to deliver end-to-end
 * encrypted requests to the bulletin board without seeing (idx, tagPreimage).
 */
public interface EncryptedBulletinBoard extends Remote {

    /**
     * Decrypts a client request encrypted with the server's public key,
     * executes add/get, and returns the reply encrypted with the client's
     * one-time reply key.
     */
    byte[] handleEncryptedRequest(byte[] encryptedPacket) throws RemoteException;

    /**
     * Returns the bulletin board server's X.509-encoded RSA public key.
     */
    byte[] getPublicKey() throws RemoteException;

    /**
     * Returns the number of cells n hosted by this bulletin board partition.
     */
    int getBoardSize() throws RemoteException;
}
