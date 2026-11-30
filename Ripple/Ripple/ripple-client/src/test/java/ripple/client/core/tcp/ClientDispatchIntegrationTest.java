package ripple.client.core.tcp;

import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInitializer;
import io.netty.channel.SimpleChannelInboundHandler;
import io.netty.channel.nio.NioEventLoopGroup;
import io.netty.channel.socket.SocketChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.channel.socket.nio.NioSocketChannel;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import ripple.client.RippleClient;
import ripple.common.entity.ClientMetadata;
import ripple.common.entity.Constants;
import ripple.common.storage.sqlite.SqliteStorage;
import ripple.common.tcp.Message;
import ripple.common.tcp.MessageCodecRegistry;
import ripple.common.tcp.MessageDecoder;
import ripple.common.tcp.MessageEncoder;
import ripple.common.tcp.PackedFrame;
import ripple.common.tcp.message.DispatchRequest;
import ripple.common.tcp.message.DispatchResponse;
import ripple.common.tcp.message.GetClientListRequest;
import ripple.common.tcp.message.GetClientListResponse;
import ripple.common.tcp.message.Result;
import ripple.common.tcp.message.SyncRequest;
import ripple.common.tcp.message.SyncResponse;

import java.sql.Statement;
import java.net.InetSocketAddress;
import java.util.Collections;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class ClientDispatchIntegrationTest {
    private final NioEventLoopGroup eventLoop = new NioEventLoopGroup(1);
    private final BlockingQueue<Message> replies = new LinkedBlockingQueue<>();
    private final RippleClient client = new RippleClient(Collections.emptyList(), (app, key, nodes) -> {
        throw new AssertionError("DISPATCH must not select a server for its list request");
    }, ":memory:", "127.0.0.1");
    private Channel listener;
    private Channel source;

    @Before
    public void connectSourceToClient() throws Exception {
        client.setWorkerGroup(eventLoop);
        listener = new ServerBootstrap().group(eventLoop).channel(NioServerSocketChannel.class)
                .childHandler(new ClientChannelInitializer(client)).bind("127.0.0.1", 0).sync().channel();
        source = new Bootstrap().group(eventLoop).channel(NioSocketChannel.class)
                .handler(new ChannelInitializer<SocketChannel>() {
                    @Override
                    protected void initChannel(SocketChannel channel) {
                        boolean packed = PackedFrame.configure(channel.pipeline());
                        MessageEncoder encoder = new MessageEncoder(packed);
                        MessageDecoder decoder = new MessageDecoder(packed);
                        MessageCodecRegistry.registerCommon(encoder, decoder);
                        channel.pipeline().addLast(encoder, decoder, new SimpleChannelInboundHandler<Message>() {
                            @Override
                            protected void channelRead0(ChannelHandlerContext ctx, Message message) {
                                replies.add(message);
                            }
                        });
                    }
                }).connect(listener.localAddress()).sync().channel();
    }

    @After
    public void closeResources() {
        if (source != null) {
            source.close().awaitUninterruptibly();
        }
        if (listener != null) {
            listener.close().awaitUninterruptibly();
        }
        eventLoop.shutdownGracefully(0, 2, TimeUnit.SECONDS).awaitUninterruptibly();
        client.getStorage().close();
    }

    @Test
    public void dispatchQueuesThenRequestsListOnTheSameTcpConnection() throws Exception {
        DispatchRequest dispatch = dispatchRequest();
        source.writeAndFlush(dispatch).sync();
        GetClientListRequest request = (GetClientListRequest) nextReply();
        DispatchResponse response = (DispatchResponse) nextReply();
        assertEquals(dispatch.getClientListSignature(), request.getClientListSignature());
        assertEquals(dispatch.getUuid(), response.getUuid());
        assertTrue(response.isSuccess());
        assertEquals(dispatch.getMessageUuid(), client.getPendingMessages().get(request.getClientListSignature()).peek().getUuid());

        GetClientListResponse emptyList = new GetClientListResponse();
        emptyList.setUuid(request.getUuid());
        emptyList.setClientListSignature(request.getClientListSignature());
        source.writeAndFlush(emptyList).sync();
        // The next response is emitted after the preceding list response has been handled.
        source.writeAndFlush(dispatch).sync();
        assertTrue(((DispatchResponse) nextReply()).isSuccess());
        assertTrue(client.getPendingMessages().isEmpty());
        assertTrue(client.getServerConnections().isEmpty());
        assertTrue(client.getClientConnections().isEmpty());
    }

    @Test
    public void outboundConnectionIsReusedAndReplacedAfterClose() throws Exception {
        ClientMetadata endpoint = new ClientMetadata("127.0.0.1", ((InetSocketAddress) listener.localAddress()).getPort());
        Channel first = client.connectToClientAsync(endpoint).get(5, TimeUnit.SECONDS);
        assertTrue(first.isActive());
        assertSame(first, client.connectToClientAsync(endpoint).get(5, TimeUnit.SECONDS));
        first.close().sync();
        Channel second = client.connectToClientAsync(endpoint).get(5, TimeUnit.SECONDS);
        assertNotSame(first, second);
        assertSame(second, client.getClientConnections().get(endpoint));
        assertTrue(second.isActive());
    }

    @Test
    public void clientReportsSyncAndDispatchStorageFailures() throws Exception {
        try (Statement statement = ((SqliteStorage) client.getStorage()).getConnection().createStatement()) {
            statement.execute("CREATE TRIGGER reject_write BEFORE INSERT ON message BEGIN SELECT RAISE(IGNORE); END");
        }
        DispatchRequest dispatch = dispatchRequest();
        SyncRequest sync = new SyncRequest();
        sync.setUuid(UUID.randomUUID());
        sync.setMessageUuid(dispatch.getMessageUuid());
        sync.setApplicationName(dispatch.getApplicationName());
        sync.setKey(dispatch.getKey());
        sync.setOperationType(dispatch.getOperationType());
        sync.setValue(dispatch.getValue());
        sync.setLastUpdate(dispatch.getLastUpdate());
        sync.setLastUpdateServerId(dispatch.getLastUpdateServerId());

        source.writeAndFlush(sync).sync();
        assertEquals(Result.STORAGE_FAILURE, ((SyncResponse) nextReply()).getResult());
        source.writeAndFlush(dispatch).sync();
        assertFalse(((DispatchResponse) nextReply()).isSuccess());
        assertTrue(client.getPendingMessages().isEmpty());
        assertFalse(client.getStorage().getMessageService().exist(dispatch.getMessageUuid()));
    }

    private Message nextReply() throws InterruptedException {
        Message reply = replies.poll(5, TimeUnit.SECONDS);
        assertNotNull("No message received from the client", reply);
        return reply;
    }

    private static DispatchRequest dispatchRequest() {
        DispatchRequest dispatch = new DispatchRequest();
        dispatch.setUuid(UUID.randomUUID());
        dispatch.setMessageUuid(UUID.randomUUID());
        dispatch.setApplicationName("app");
        dispatch.setKey("key");
        dispatch.setClientListSignature("stored-at-source");
        dispatch.setOperationType(Constants.MESSAGE_TYPE_UPDATE);
        dispatch.setValue("value");
        dispatch.setLastUpdate(new Date());
        dispatch.setLastUpdateServerId(1);
        return dispatch;
    }
}
