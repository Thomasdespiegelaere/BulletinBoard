package client;

import shared.BulletinBoard;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.Scanner;

/**
 * Interactive CLI entry point for a bulletin-board client.
 * Usage: java client.ClientMain [host] [port]
 */
public class ClientMain {
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 1099;
    private static final String SERVICE_NAME = "BulletinBoard";

    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : DEFAULT_HOST;
        int port = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_PORT;

        Registry registry = LocateRegistry.getRegistry(host, port);
        BulletinBoard board = (BulletinBoard)registry.lookup(SERVICE_NAME);
        ProtocolClient client = new ProtocolClient(board);

        runInteractive(board, client);
    }

    private static void runInteractive(BulletinBoard board, ProtocolClient client) throws Exception {
        Scanner scanner = new Scanner(System.in);
        ContactChannels activeContact = null; // TODO: update to handle multiple channels and not just one

        System.out.println("Connected to BulletinBoard (n = " + board.getBoardSize() + " cells).");
        printHelp();

        while (true) {
            System.out.print("> ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String line = scanner.nextLine().trim();
            if (line.isEmpty()) {
                continue;
            }

            String[] parts = line.split("\\s+", 2);
            String cmd = parts[0].toLowerCase();
            String arg = parts.length > 1 ? parts[1] : "";

            switch (cmd) {
                case "new" -> {
                    activeContact = ContactChannels.createInitial(board.getBoardSize());
                    System.out.println("Created bidirectional channels: " + activeContact);
                    System.out.println("Share this setup token with your peer:");
                    System.out.println(activeContact.toPeerSetupToken());
                }
                case "join" -> {
                    if (arg.isEmpty()) {
                        System.out.println("Usage: join <setup-token>");
                    } else {
                        activeContact = ContactChannels.fromPeerSetupToken(arg);
                        System.out.println("Joined contact: " + activeContact);
                    }
                }
                case "send" -> {
                    if (activeContact == null) {
                        System.out.println("No active contact. Run 'new' or 'join <token>' first.");
                    } else if (arg.isEmpty()) {
                        System.out.println("Usage: send <message>");
                    } else {
                        client.send(activeContact.sendChannel(), arg);
                        System.out.println("Sent! Next send state: " + activeContact.sendChannel());
                    }
                }
                case "receive" -> {
                    if (activeContact == null) {
                        System.out.println("No active contact. Run 'new' or 'join <token>' first.");
                    } else {
                        String msg = client.receiveString(activeContact.receiveChannel());
                        if (msg == null) {
                            System.out.println("No message available (null).");
                        } else {
                            System.out.println("Received: " + msg);
                            System.out.println("Next receive state: " + activeContact.receiveChannel());
                        }
                    }
                }
                case "state" -> System.out.println(activeContact == null ? "No active contact." : activeContact);
                case "help" -> printHelp();
                case "quit", "exit" -> {
                    return;
                }
                default -> System.out.println("Unknown command. Type 'help' for commands.");
            }
        }
    }

    private static void printHelp() {
        System.out.println("""
                Commands:
                  new            Create a bidirectional contact (prints setup token for peer)
                  join <token>   Join a contact using the peer's setup token
                  send <msg>     Send a message on the outgoing channel
                  receive        Poll the incoming channel for the next message
                  state          Show current send and receive channel states
                  quit           Exit""");
    }
}
