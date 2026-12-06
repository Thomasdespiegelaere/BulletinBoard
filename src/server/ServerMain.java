package server;

import shared.EncryptedBulletinBoard;

import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;

/**
 * Entry point to start the Public Bulletin Board RMI server.
 * Usage: java server.ServerMain [port] [boardSize] [objectPort]
 */
public class ServerMain {
    public static final int DEFAULT_PORT = 1099;
    public static final int DEFAULT_BOARD_SIZE = 100;
    public static final String SERVICE_NAME = "BulletinBoard";

    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        int boardSize = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_BOARD_SIZE;
        int objectPort = args.length > 2 ? Integer.parseInt(args[2]) : 0;

        Registry registry = LocateRegistry.createRegistry(port);
        EncryptedBulletinBoard board = new BulletinBoardServer(boardSize, objectPort);
        registry.rebind(SERVICE_NAME, board);

        System.out.printf("BulletinBoard RMI server started on port %d (boardSize=%d, objectPort=%d, service=%s)%n",
                port, boardSize, objectPort, SERVICE_NAME);
        System.out.println("Press Ctrl+C to stop.");
    }
}
