package mix;

import shared.MixNode;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Entry point to start a Poisson mix node RMI server.
 * Usage: java mix.MixMain [name] [port] [meanDelayMs] [objectPort]
 */
public class MixMain {
    public static final String DEFAULT_NAME = "mix-1";
    public static final int DEFAULT_PORT = 1101;
    public static final long DEFAULT_MEAN_DELAY_MS = 200;

    public static void main(String[] args) throws Exception {
        String name = args.length > 0 ? args[0] : DEFAULT_NAME;
        int port = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_PORT;
        long meanDelayMs = args.length > 2 ? Long.parseLong(args[2]) : DEFAULT_MEAN_DELAY_MS;
        int objectPort = args.length > 3 ? Integer.parseInt(args[3]) : 0;

        Registry registry = LocateRegistry.createRegistry(port);
        MixNode mixNode = new MixNodeServer(name, meanDelayMs, objectPort);
        registry.rebind(MixNodeServer.MIX_SERVICE_NAME, mixNode);

        System.out.printf("MixNode '%s' started on port %d (meanDelay=%dms, objectPort=%d)%n",
                name, port, meanDelayMs, objectPort);
        System.out.println("Press Ctrl+C to stop.");
    }
}
