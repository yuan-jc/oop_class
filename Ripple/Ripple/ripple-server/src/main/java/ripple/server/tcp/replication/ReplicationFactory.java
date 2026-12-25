package ripple.server.tcp.replication;

import ripple.common.config.RippleConfig;
import ripple.common.tcp.MessageDecoder;
import ripple.common.tcp.MessageEncoder;
import ripple.common.tcp.MessageType;
import ripple.server.core.Node;
import ripple.server.tcp.handler.SyncRequestHandler;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Server replication products, independent of the framing family. */
public abstract class ReplicationFactory {
    public abstract ReplicationSender createSender();
    public abstract ReplicationReceiver createReceiver(Node node);

    public void registerBatchCodec(MessageEncoder encoder, MessageDecoder decoder) {
        // Single-mode nodes do not accept batch frames.
    }

    public static ReplicationFactory configured() {
        return select(System.getProperty("ripple.sync.mode"), System.getenv("RIPPLE_SYNC_MODE"),
                RippleConfig.get("ripple.sync.mode", "single"), RippleConfig.get("ripple.sync.batchPeers", ""));
    }

    static ReplicationFactory select(String system, String environment, String configured, String endpoints) {
        String mode = (system != null ? system : environment != null ? environment : configured).trim();
        switch (mode) {
            case "single": return new SingleReplicationFactory();
            case "batch": return new BatchReplicationFactory(parseEndpoints(endpoints));
            default: throw new IllegalArgumentException("ripple.sync.mode / RIPPLE_SYNC_MODE must be single or batch: " + mode);
        }
    }

    private static Set<String> parseEndpoints(String endpoints) {
        Set<String> result = new HashSet<>();
        if (!endpoints.trim().isEmpty()) {
            for (String token : endpoints.split(",", -1)) {
                String endpoint = token.trim();
                if (!endpoint.matches("(?:[a-zA-Z0-9_.-]+|\\[[a-fA-F0-9:.]+\\]):[1-9][0-9]{0,4}")
                        || Integer.parseInt(endpoint.substring(endpoint.lastIndexOf(':') + 1)) > 65535) {
                    throw new IllegalArgumentException("Invalid ripple.sync.batchPeers endpoint: " + endpoint);
                }
                result.add(endpoint);
            }
        }
        return Collections.unmodifiableSet(result);
    }
}

final class SingleReplicationFactory extends ReplicationFactory {
    @Override public ReplicationSender createSender() { return new SingleReplicationSender(); }
    @Override public ReplicationReceiver createReceiver(Node node) {
        return new ReplicationReceiver(new SyncRequestHandler(node));
    }
}

final class BatchReplicationFactory extends ReplicationFactory {
    private final Set<String> endpoints;
    private final BatchPolicy batchPolicy;

    BatchReplicationFactory(Set<String> endpoints) {
        this(endpoints, new DefaultBatchPolicy());
    }

    BatchReplicationFactory(Set<String> endpoints, BatchPolicy batchPolicy) {
        this.endpoints = endpoints;
        this.batchPolicy = batchPolicy;
    }

    @Override public ReplicationSender createSender() { return new BatchReplicationSender(endpoints, batchPolicy); }
    @Override public ReplicationReceiver createReceiver(Node node) {
        return new BatchReplicationReceiver(new SyncRequestHandler(node));
    }

    @Override public void registerBatchCodec(MessageEncoder encoder, MessageDecoder decoder) {
        SyncBatchCodec codec = new SyncBatchCodec();
        encoder.registerEncoder(MessageType.SYNC_BATCH_REQUEST, codec);
        decoder.registerDecoder(MessageType.SYNC_BATCH_REQUEST, codec);
    }
}
