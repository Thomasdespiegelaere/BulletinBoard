package client;

/**
 * Bidirectional messaging state between two users.
 *
 * Uses two completely independent unidirectional ChannelStates:
 * - sendChannel:    outgoing messages (this user -> peer)
 * - receiveChannel: incoming messages (peer -> this user)
 */
public record ContactChannels(ChannelState sendChannel, ChannelState receiveChannel) {
    /**
     * Creates two independent initial channels for a new bidirectional contact.
     */
    public static ContactChannels createInitial(int boardSize) {
        return new ContactChannels(
                ChannelState.createInitial(boardSize),
                ChannelState.createInitial(boardSize)
        );
    }

    /**
     * Encodes both directional states into a single token to give to the peer.
     * Format: initiatorSendToken:initiatorReceiveToken
     */
    public String toPeerSetupToken() {
        return sendChannel.toSetupToken() + ":" + receiveChannel.toSetupToken();
    }

    /**
     * Decodes a setup token from the peer, swapping directions so that the
     * initiator's send channel becomes our receive channel and vice versa.
     */
    public static ContactChannels fromPeerSetupToken(String token) {
        String[] parts = token.trim().split(":");
        if (parts.length != 2) {
            throw new IllegalArgumentException("Invalid setup token format");
        }
        ChannelState peerSend = ChannelState.fromSetupToken(parts[0]);
        ChannelState peerReceive = ChannelState.fromSetupToken(parts[1]);
        return new ContactChannels(peerReceive, peerSend);
    }

    @Override
    public String toString() {
        return String.format("send=%s | receive=%s", sendChannel, receiveChannel);
    }
}
