package client;

import java.io.BufferedWriter;
import java.nio.file.Files;
import java.nio.file.Path;

public class SetupGenerator {
    public static void main(String[] args) throws Exception {
        int numClients = 20;
        int boardSize = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        Path outputFile = Path.of("src/client/channels.csv");

        try (BufferedWriter writer = Files.newBufferedWriter(outputFile)) {
            for (int i = 1; i <= numClients; i++) {
                for (int j = 1; j <= numClients; j++) {
                    if (i == j) {
                        continue; // Don't make channel for yourself
                    }

                    String sender = "client-" + i;
                    String receiver = "client-" + j;

                    // Create initial (K_AB, idx_AB, tag_AB) for sender -> receiver
                    ChannelState state = ChannelState.createInitial(boardSize);

                    // Write: sender,receiver,base64Token
                    writer.write(sender + "," + receiver + "," + state.toSetupToken());
                    writer.newLine();
                }
            }
        }
        System.out.println("Generated " + outputFile.toAbsolutePath());
    }
}