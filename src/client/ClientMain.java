package client;

import shared.BulletinBoard;

import java.lang.reflect.Array;
import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.util.*;

/**
 * Interactive CLI entry point for a bulletin-board client.
 * Usage: java client.ClientMain [host] [port]
 */
public class ClientMain {
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 1099;
    private static final String DEFAULT_MODE = "Interactive";
    private static final String DEFAULT_ID = "client-1";
    private static final String SERVICE_NAME = "BulletinBoard";

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : DEFAULT_MODE;
        String id = args.length > 1 ? args[1] : DEFAULT_ID;
        String host = args.length > 2 ? args[2] : DEFAULT_HOST;
        int port = args.length > 3 ? Integer.parseInt(args[3]) : DEFAULT_PORT;
        String mixNodes = args.length > 4 ? args[4] : "";

        BulletinBoard board;
        if (!mixNodes.isBlank()) {
            board = new MixBulletinBoardProxy(host, port, mixNodes);
            System.out.println("Routing traffic through mix network: " + mixNodes);
        } else {
            Registry registry = LocateRegistry.getRegistry(host, port);
            board = (BulletinBoard) registry.lookup(SERVICE_NAME);
        }
        ProtocolClient client = new ProtocolClient(board);

        if (Objects.equals(mode, "Interactive"))
            runInteractive(board, client);
        else if (Objects.equals(mode, "Auto"))
            runAuto(id, board, client);
    }

    private static void runInteractive(BulletinBoard board, ProtocolClient client) throws Exception {
        Scanner scanner = new Scanner(System.in);
        Dictionary<String, ContactChannels> channels = new Hashtable<>();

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

            String[] parts = line.split("\\s+", 3);
            String cmd = parts[0].toLowerCase();
            String arg1 = parts.length > 1 ? parts[1] : "";
            String arg2 = parts.length > 2 ? parts[2] : "";

            switch (cmd) {
                case "new" -> {
                    if(arg1.isEmpty()) {
                        System.out.println("Usage: new <name>");
                    }
                    else {
                        ContactChannels channel = ContactChannels.createInitial(board.getBoardSize());
                        System.out.println("Created bidirectional channels: " + channel);
                        System.out.println("Share this setup token with your peer:");
                        System.out.println(channel.toPeerSetupToken());
                        channels.put(arg1, channel);
                    }
                }
                case "join" -> {
                    if (arg1.isEmpty() || arg2.isEmpty()) {
                        System.out.println("Usage: join <name> <setup-token>");
                    } else {
                        ContactChannels channel = ContactChannels.fromPeerSetupToken(arg2);
                        System.out.println("Joined contact: " + channel);
                        channels.put(arg1, channel);
                    }
                }
                case "send" -> {
                    if (channels == null) {
                        System.out.println("No active contacts. Run 'new' or 'join' first.");
                    } else if (arg1.isEmpty() || arg2.isEmpty()) {
                        System.out.println("Usage: send <name> <message>");
                    } else {
                        client.send(channels.get(arg1).sendChannel(), arg2);
                        System.out.println("Sent! Next send state: " + channels.get(arg1).sendChannel());
                    }
                }
                case "receive" -> {
                    if (channels == null) {
                        System.out.println("No active contacts. Run 'new' or 'join' first.");
                    } else {
                        if(arg1.isEmpty()){
                            System.out.println("Usage: receive <name>");
                        }
                        else {
                            ProtocolClient.ReceivedMessage msg = client.receive(channels.get(arg1).receiveChannel());
                            if (msg == null) {
                                System.out.println("No message available (null).");
                            } else {
                                System.out.println("[" + msg.formattedTime() + "] " + msg.text());
                                System.out.println("Next receive state: " + channels.get(arg1).receiveChannel());
                            }
                        }
                    }
                }
                case "state" -> System.out.println(channels == null ? "No active contacts." : channels);
                case "list" -> channels.keys().asIterator().forEachRemaining(System.out::println);
                case "help" -> printHelp();
                case "quit", "exit" -> {
                    return;
                }
                default -> System.out.println("Unknown command. Type 'help' for commands.");
            }
        }
    }

    private static void runAuto(String id, BulletinBoard board, ProtocolClient client) throws Exception {
        Dictionary<String, ContactChannels> channels = new Hashtable<>();
        channels = loadContacts(id, Path.of("src/client/channels.csv"));
        List<String> contacts = Collections.list(channels.keys());
        Random rnd = new Random();

        while(true){
            String contact = contacts.get(rnd.nextInt(0, contacts.size()));
            client.send(channels.get(contact).sendChannel(), "test message");
            System.out.println("Message sent to " + contact);

            for(String name : contacts){
                ProtocolClient.ReceivedMessage msg = client.receive(channels.get(name).receiveChannel());
                if (msg != null)
                    System.out.println("[" + msg.formattedTime() + "] " + msg.text() + " from " + name);
            }
            Thread.sleep(1000);
        }
    }

    public static Dictionary<String, ContactChannels> loadContacts(String myId, Path csvFile) throws Exception {
        Map<String, ChannelState> sendMap = new HashMap<>();
        Map<String, ChannelState> receiveMap = new HashMap<>();

        for (String line : Files.readAllLines(csvFile)) {
            if (line.isBlank()) continue;
            String[] parts = line.split(",");
            String sender = parts[0];
            String receiver = parts[1];
            String token = parts[2];

            if (sender.equals(myId)) {
                // Outgoing channel: myId -> receiver
                sendMap.put(receiver, ChannelState.fromSetupToken(token));
            } else if (receiver.equals(myId)) {
                // Incoming channel: sender -> myId
                receiveMap.put(sender, ChannelState.fromSetupToken(token));
            }
        }

        Dictionary<String, ContactChannels> contacts = new Hashtable<>();
        for (String peerId : sendMap.keySet()) {
            contacts.put(peerId, new ContactChannels(sendMap.get(peerId), receiveMap.get(peerId)));
        }
        return contacts;
    }

    private static void printHelp() {
        System.out.println("""
                Commands:
                  new <name>          Create a bidirectional contact (prints setup token for peer)
                  join <name> <token> Join a contact using the peer's setup token
                  send <name> <msg>   Send a message on the outgoing channel
                  receive <name>      Poll the incoming channel for the next message
                  state               Show current send and receive channel states
                  list                Show list of all contacts
                  quit                Exit""");
    }
}
