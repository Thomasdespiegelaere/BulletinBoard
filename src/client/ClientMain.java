package client;

import shared.BulletinBoard;

import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.registry.LocateRegistry;
import java.rmi.registry.Registry;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

/**
 * CLI entry point for a bulletin-board client (Interactive chat or Auto mode).
 * Usage: java -cp out client.ClientMain [Interactive|Auto] [id] [host] [port] [mixNodes]
 */
public class ClientMain {
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 1099;
    private static final String DEFAULT_MODE = "Interactive";
    private static final String DEFAULT_ID = "client-1";
    private static final String SERVICE_NAME = "BulletinBoard";
    private static final long POLL_INTERVAL_MS = 1500;
    private static final DateTimeFormatter CHAT_TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private record ChatEntry(String sender, String text, long timestamp) {
        String formatted() {
            String time = Instant.ofEpochMilli(timestamp)
                    .atZone(ZoneId.systemDefault())
                    .format(CHAT_TIME);
            return "[" + time + "] " + sender + ": " + text;
        }
    }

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
        Map<String, ContactChannels> channels = new HashMap<>();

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
                    if (arg1.isEmpty()) {
                        System.out.println("Usage: new <name>");
                    } else {
                        ContactChannels channel = ContactChannels.createInitial(board.getBoardSize());
                        channels.put(arg1, channel);
                        System.out.println("Created contact '" + arg1 + "'. Share this setup token with your peer:");
                        System.out.println(channel.toPeerSetupToken());
                    }
                }
                case "join" -> {
                    if (arg1.isEmpty() || arg2.isEmpty()) {
                        System.out.println("Usage: join <name> <setup-token>");
                    } else {
                        ContactChannels channel = ContactChannels.fromPeerSetupToken(arg2);
                        channels.put(arg1, channel);
                        System.out.println("Joined contact '" + arg1 + "'. Type 'chat " + arg1 + "' to start messaging.");
                    }
                }
                case "chat" -> {
                    if (arg1.isEmpty()) {
                        System.out.println("Usage: chat <name>");
                    } else if (!channels.containsKey(arg1)) {
                        System.out.println("Unknown contact '" + arg1 + "'. Run 'new' or 'join' first.");
                    } else {
                        openChat(arg1, channels.get(arg1), client, scanner);
                    }
                }
                case "list" -> {
                    if (channels.isEmpty()) {
                        System.out.println("No contacts yet. Run 'new <name>' or 'join <name> <token>'.");
                    } else {
                        channels.keySet().stream().sorted().forEach(name -> System.out.println("  - " + name));
                    }
                }
                case "state" -> System.out.println(channels.isEmpty() ? "No active contacts." : channels);
                case "help" -> printHelp();
                case "quit", "exit" -> {
                    return;
                }
                default -> System.out.println("Unknown command. Type 'help' for commands.");
            }
        }
    }

    private static void openChat(
            String name,
            ContactChannels contact,
            ProtocolClient client,
            Scanner scanner) throws Exception {
        System.out.println("--- Chat with " + name + " (type '/back' to return) ---");

        ScheduledExecutorService poller = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "chat-poller-" + name);
            t.setDaemon(true);
            return t;
        });

        poller.scheduleWithFixedDelay(
                () -> pollChat(name, contact.receiveChannel(), client),
                0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS
        );

        try {
            while (true) {
                System.out.print("[" + name + "] > ");
                if (!scanner.hasNextLine()) {
                    return;
                }
                String line = scanner.nextLine().trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.equalsIgnoreCase("/back") || line.equalsIgnoreCase("/exit")) {
                    System.out.println("--- Left chat with " + name + " ---");
                    return;
                }
                if (line.equalsIgnoreCase("/state")) {
                    System.out.println(contact);
                    continue;
                }

                long sentAt = System.currentTimeMillis();
                client.send(contact.sendChannel(), line);
                ChatEntry entry = new ChatEntry("You", line, sentAt);
                System.out.println(entry.formatted());
            }
        } finally {
            poller.shutdownNow();
        }
    }

    private static void pollChat(
            String name,
            ChannelState receiveChannel,
            ProtocolClient client) {
        try {
            ProtocolClient.ReceivedMessage msg;
            while ((msg = client.receive(receiveChannel)) != null) {
                ChatEntry entry = new ChatEntry(name, msg.text(), msg.timestamp());
                System.out.println("\r" + entry.formatted());
                System.out.print("[" + name + "] > ");
                System.out.flush();
            }
        } catch (Exception e) {
            // Ignore transient polling errors so the chat poller keeps running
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
                  chat <name>         Open an interactive chat with a contact
                  list                Show all contacts
                  state               Show current send and receive channel states
                  quit                Exit""");
    }
}
