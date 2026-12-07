package client;

import shared.BulletinBoard;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * CLI entry point for a bulletin-board client (Interactive chat or Auto mode).
 * Usage: java -cp out client.ClientMain <Interactive|Auto> <id> <host|serversCsv> <port> <mixNodes>
 */
public class ClientMain {
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 1099;
    private static final String DEFAULT_MODE = "Interactive";
    private static final String DEFAULT_ID = "client-1";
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

    private record GroupChat(String name, String groupId, List<String> members) {
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length > 0 ? args[0] : DEFAULT_MODE;
        String id = args.length > 1 ? args[1] : DEFAULT_ID;
        String host = args.length > 2 ? args[2] : DEFAULT_HOST;
        int port = args.length > 3 ? Integer.parseInt(args[3]) : DEFAULT_PORT;
        String mixNodes = args.length > 4 ? args[4] : "";

        String serversCsv = host.contains(":") ? host : (host + ":" + port);

        if (mixNodes.isBlank()) {
            System.err.println("Error: mixNodes argument is required. Direct connections without a mix network are disabled.");
            System.err.println("Usage: java -cp out client.ClientMain <Interactive|Auto> <id> <host|serversCsv> <port> <mixNodes>");
            System.exit(1);
        }

        BulletinBoard board = new MixBulletinBoardProxy(serversCsv, mixNodes);
        System.out.println("Routing traffic to partitions [" + serversCsv + "] through mix network: " + mixNodes);
        ProtocolClient client = new ProtocolClient(board);

        if (Objects.equals(mode, "Interactive"))
            runInteractive(board, client);
        else if (Objects.equals(mode, "Auto"))
            runAuto(id, board, client);
    }

    private static void runInteractive(BulletinBoard board, ProtocolClient client) throws Exception {
        Scanner scanner = new Scanner(System.in);
        Map<String, ContactChannels> channels = new HashMap<>();
        Map<String, List<ChatEntry>> directHistory = new HashMap<>();
        Map<String, GroupChat> groups = new HashMap<>();
        Map<String, List<ChatEntry>> groupHistory = new ConcurrentHashMap<>();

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
                        directHistory.put(arg1, Collections.synchronizedList(new ArrayList<>()));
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
                        directHistory.put(arg1, Collections.synchronizedList(new ArrayList<>()));
                        System.out.println("Joined contact '" + arg1 + "'. Type 'chat " + arg1 + "' to start messaging.");
                    }
                }
                case "chat" -> {
                    if (arg1.isEmpty()) {
                        System.out.println("Usage: chat <name>");
                    } else if (!channels.containsKey(arg1)) {
                        System.out.println("Unknown contact '" + arg1 + "'. Run 'new' or 'join' first.");
                    } else {
                        openChat(arg1, channels.get(arg1), directHistory, groupHistory, client, scanner);
                    }
                }
                case "group" -> handleGroupCommand(line, channels, directHistory, groups, groupHistory, client, scanner);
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

    private static void handleGroupCommand(
            String line,
            Map<String, ContactChannels> channels,
            Map<String, List<ChatEntry>> directHistory,
            Map<String, GroupChat> groups,
            Map<String, List<ChatEntry>> groupHistory,
            ProtocolClient client,
            Scanner scanner) throws Exception {

        String[] tokens = line.split("\\s+");
        if (tokens.length < 2) {
            System.out.println("Usage: group <new|join|chat|list> ...");
            return;
        }

        switch (tokens[1].toLowerCase()) {
            case "new" -> {
                if (tokens.length < 4) {
                    System.out.println("Usage: group new <groupName> <member1> [member2 ...]");
                    return;
                }
                String groupName = tokens[2];
                List<String> members = validateMembers(Arrays.asList(tokens).subList(3, tokens.length), channels);
                if (members == null) {
                    return;
                }
                String groupId = CryptoUtils.generateGroupId();
                groups.put(groupName, new GroupChat(groupName, groupId, members));
                groupHistory.computeIfAbsent(groupId, k -> Collections.synchronizedList(new ArrayList<>()));
                System.out.println("Created group '" + groupName + "' with members " + members);
                System.out.println("Share this group ID hash with the members:");
                System.out.println(groupId);
            }
            case "join" -> {
                if (tokens.length < 5) {
                    System.out.println("Usage: group join <groupName> <groupId> <member1> [member2 ...]");
                    return;
                }
                String groupName = tokens[2];
                String groupId = tokens[3];
                List<String> members = validateMembers(Arrays.asList(tokens).subList(4, tokens.length), channels);
                if (members == null) {
                    return;
                }
                groups.put(groupName, new GroupChat(groupName, groupId, members));
                groupHistory.computeIfAbsent(groupId, k -> Collections.synchronizedList(new ArrayList<>()));
                System.out.println("Joined group '" + groupName + "' with members " + members);
            }
            case "chat" -> {
                if (tokens.length < 3) {
                    System.out.println("Usage: group chat <groupName>");
                    return;
                }
                GroupChat group = groups.get(tokens[2]);
                if (group == null) {
                    System.out.println("Unknown group '" + tokens[2] + "'. Run 'group new' or 'group join' first.");
                    return;
                }
                openGroupChat(group, channels, directHistory, groupHistory, client, scanner);
            }
            case "list" -> {
                if (groups.isEmpty()) {
                    System.out.println("No groups yet.");
                } else {
                    groups.values().forEach(g ->
                            System.out.println("  - " + g.name() + " " + g.members() + " (id=" + g.groupId() + ")"));
                }
            }
            default -> System.out.println("Usage: group <new|join|chat|list> ...");
        }
    }

    private static List<String> validateMembers(List<String> members, Map<String, ContactChannels> channels) {
        List<String> unique = new ArrayList<>(new LinkedHashSet<>(members));
        for (String member : unique) {
            if (!channels.containsKey(member)) {
                System.out.println("Unknown contact '" + member + "'. Add them with 'new' or 'join' first.");
                return null;
            }
        }
        return unique;
    }

    private static void openChat(
            String name,
            ContactChannels contact,
            Map<String, List<ChatEntry>> directHistory,
            Map<String, List<ChatEntry>> groupHistory,
            ProtocolClient client,
            Scanner scanner) throws Exception {

        List<ChatEntry> chatHistory = directHistory.get(name);
        String prompt = "[" + name + "] > ";

        System.out.println("--- Chat with " + name + " (type '/back' to return, '/history' to reprint) ---");
        printHistory(chatHistory);

        AtomicBoolean running = new AtomicBoolean(true);
        ScheduledExecutorService poller = createPoller("chat-poller-" + name);
        poller.scheduleWithFixedDelay(
                () -> pollMember(name, contact.receiveChannel(), "", prompt, directHistory, groupHistory, client, running),
                0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS
        );

        try {
            while (true) {
                System.out.print(prompt);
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
                if (line.equalsIgnoreCase("/history")) {
                    printHistory(chatHistory);
                    continue;
                }
                if (line.equalsIgnoreCase("/state")) {
                    System.out.println(contact);
                    continue;
                }

                long sentAt = System.currentTimeMillis();
                try {
                    client.send(contact.sendChannel(), line, "", sentAt);
                } catch (IllegalArgumentException e) {
                    System.out.println("Error: " + e.getMessage());
                    continue;
                }
                ChatEntry entry = new ChatEntry("You", line, sentAt);
                chatHistory.add(entry);
                System.out.println(entry.formatted());
            }
        } finally {
            stopPoller(poller, running);
        }
    }

    private static void openGroupChat(
            GroupChat group,
            Map<String, ContactChannels> channels,
            Map<String, List<ChatEntry>> directHistory,
            Map<String, List<ChatEntry>> groupHistory,
            ProtocolClient client,
            Scanner scanner) throws Exception {

        List<ChatEntry> chatHistory = groupHistory.computeIfAbsent(
                group.groupId(), k -> Collections.synchronizedList(new ArrayList<>()));
        String prompt = "[group:" + group.name() + "] > ";

        System.out.println("--- Group '" + group.name() + "' " + group.members()
                + " (type '/back' to return, '/history' to reprint) ---");
        printHistory(chatHistory);

        AtomicBoolean running = new AtomicBoolean(true);
        ScheduledExecutorService poller = createPoller("group-poller-" + group.name());
        poller.scheduleWithFixedDelay(() -> {
            for (String member : group.members()) {
                if (!running.get()) {
                    break;
                }
                pollMember(member, channels.get(member).receiveChannel(), group.groupId(),
                        prompt, directHistory, groupHistory, client, running);
            }
        }, 0, POLL_INTERVAL_MS, TimeUnit.MILLISECONDS);

        try {
            while (true) {
                System.out.print(prompt);
                if (!scanner.hasNextLine()) {
                    return;
                }
                String line = scanner.nextLine().trim();
                if (line.isEmpty()) {
                    continue;
                }
                if (line.equalsIgnoreCase("/back") || line.equalsIgnoreCase("/exit")) {
                    System.out.println("--- Left group '" + group.name() + "' ---");
                    return;
                }
                if (line.equalsIgnoreCase("/history")) {
                    printHistory(chatHistory);
                    continue;
                }

                long sentAt = System.currentTimeMillis();
                try {
                    for (String member : group.members()) {
                        client.send(channels.get(member).sendChannel(), line, group.groupId(), sentAt);
                    }
                } catch (IllegalArgumentException e) {
                    System.out.println("Error: " + e.getMessage());
                    continue;
                }
                ChatEntry entry = new ChatEntry("You", line, sentAt);
                chatHistory.add(entry);
                System.out.println(entry.formatted());
            }
        } finally {
            stopPoller(poller, running);
        }
    }

    /**
     * Polls one contact's receiveChannel and routes each incoming message by its
     * encrypted groupId: empty -> direct chat history, non-empty -> that group's history.
     * Prints immediately if the message belongs to the currently open chat/group.
     */
    private static void pollMember(
            String fromContact,
            ChannelState receiveChannel,
            String activeGroupId,
            String prompt,
            Map<String, List<ChatEntry>> directHistory,
            Map<String, List<ChatEntry>> groupHistory,
            ProtocolClient client,
            AtomicBoolean running) {
        try {
            ProtocolClient.ReceivedMessage msg;
            while (running.get() && (msg = client.receive(receiveChannel)) != null) {
                ChatEntry entry = new ChatEntry(fromContact, msg.text(), msg.timestamp());
                String msgGroupId = msg.groupId() == null ? "" : msg.groupId();

                if (msgGroupId.isEmpty()) {
                    directHistory.get(fromContact).add(entry);
                } else {
                    groupHistory.computeIfAbsent(msgGroupId, k -> Collections.synchronizedList(new ArrayList<>()))
                            .add(entry);
                }

                if (running.get() && msgGroupId.equals(activeGroupId)) {
                    System.out.println("\r" + entry.formatted());
                    System.out.print(prompt);
                    System.out.flush();
                }
            }
        } catch (Exception e) {
            // Ignore transient polling errors so the chat poller keeps running
        }
    }

    private static ScheduledExecutorService createPoller(String threadName) {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, threadName);
            t.setDaemon(true);
            return t;
        });
    }

    private static void stopPoller(ScheduledExecutorService poller, AtomicBoolean running) {
        running.set(false);
        poller.shutdown();
        try {
            if (!poller.awaitTermination(5, TimeUnit.SECONDS)) {
                poller.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void printHistory(List<ChatEntry> chatHistory) {
        List<ChatEntry> snapshot;
        synchronized (chatHistory) {
            snapshot = new ArrayList<>(chatHistory);
        }
        snapshot.sort(Comparator.comparingLong(ChatEntry::timestamp));
        for (ChatEntry entry : snapshot) {
            System.out.println(entry.formatted());
        }
    }

    private static void runAuto(String id, BulletinBoard board, ProtocolClient client) throws Exception {
        Dictionary<String, ContactChannels> channels;
        channels = loadContacts(id, Path.of("src/client/channels.csv"));
        List<String> contacts = Collections.list(channels.keys());
        Random rnd = new Random();

        while (true) {
            String contact = contacts.get(rnd.nextInt(0, contacts.size()));
            client.send(channels.get(contact).sendChannel(), "test message");
            System.out.println("Message sent to " + contact);

            for (String name : contacts) {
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
                  new <name>                                    Create a contact (prints setup token)
                  join <name> <token>                           Join a contact using their setup token
                  chat <name>                                   Open a 1-to-1 chat
                  group new <name> <member1> [member2 ...]      Create a group (prints SHA-256 group ID)
                  group join <name> <groupId> <m1> [m2 ...]     Join a group with its group ID
                  group chat <name>                             Open a group chat
                  group list                                    List all groups
                  list                                          List all contacts
                  state                                         Show current channel states
                  quit                                          Exit""");
    }
}
