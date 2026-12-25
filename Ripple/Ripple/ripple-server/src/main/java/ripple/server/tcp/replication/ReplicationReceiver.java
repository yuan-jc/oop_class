package ripple.server.tcp.replication;

import ripple.common.tcp.Handler;
import ripple.common.tcp.MessageHandler;
import ripple.common.tcp.MessageType;

/** Ordinary replication requests always use the existing synchronization handler. */
public class ReplicationReceiver {
    protected final Handler single;

    ReplicationReceiver(Handler single) {
        this.single = single;
    }

    public void install(MessageHandler handler) {
        handler.registerHandler(MessageType.SYNC_REQUEST, single);
    }
}
