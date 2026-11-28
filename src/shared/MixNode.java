package shared;

import java.rmi.Remote;
import java.rmi.RemoteException;

/**
 * Remote RMI interface for a node in the Poisson mix network.
 */
public interface MixNode extends Remote {

    /**
     * Strips one onion layer, applies a random exponential (Poisson) delay,
     * forwards the inner packet to the next hop, encrypts the reply with the
     * layer's one-time reply key, applies a return delay, and returns it.
     */
    byte[] forward(byte[] onionPacket) throws RemoteException;

    /**
     * Returns this mix node's X.509-encoded RSA public key.
     */
    byte[] getPublicKey() throws RemoteException;
}
