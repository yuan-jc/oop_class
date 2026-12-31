package ripple.client;

import ripple.common.entity.ClientMetadata;
import ripple.common.tcp.Message;

/** One submission with an already assigned operation ID. */
@FunctionalInterface
interface PublicationSender {
    void submit(ClientMetadata target, Message request);
}
