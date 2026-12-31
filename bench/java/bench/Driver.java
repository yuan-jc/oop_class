package bench;

import io.netty.channel.Channel;
import ripple.client.RippleClient;
import ripple.client.core.HashingBasedSelector;
import ripple.common.entity.NodeMetadata;
import ripple.common.hashing.ModHashing;
import ripple.common.tcp.Message;
import ripple.common.tcp.message.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 外部测试驱动：加载 Ripple 发行包，通过 bench 的观察版 ClientChannelInitializer
 * 在所有真实客户端处理器执行完后记录事件；不修改 Ripple 源码或 JAR。
 */
public class Driver implements Bridge.Listener {
    private static final int HEADER_BYTES = 17; // "RB1:" + 12 位序号 + ":"
    private final Path root;
    private final int id;
    private final PrintWriter events;
    private final Map<UUID, Long> pending = new ConcurrentHashMap<>();
    private final AtomicBoolean subscribed = new AtomicBoolean();
    private RippleClient client;
    private int payloadSize;
    private long payloadSeed;
    private String payloadMode = "random";
    private String[] payloadChunks = new String[0];

    private Driver(Path root, int id, String role) throws Exception {
        this.root = root;
        this.id = id;
        events = new PrintWriter(new OutputStreamWriter(
                new FileOutputStream(root.resolve(role + "-" + id + ".jsonl").toFile()), StandardCharsets.UTF_8), true);
        Bridge.listener = this;
    }

    private static double now() {
        Instant value = Instant.now();
        return value.getEpochSecond() + value.getNano() / 1e9;
    }

    private synchronized void event(String type, long seq, String uuid, boolean ok, double lag) {
        events.printf(Locale.ROOT,
                "{\"event\":\"%s\",\"seq\":%d,\"id\":%d,\"time\":%.9f,\"uuid\":\"%s\",\"ok\":%s,\"lag_ms\":%.4f}%n",
                type, seq, id, now(), uuid, ok, lag);
    }

    private synchronized void valueEvent(String type, long seq, String uuid, boolean ok, double lag,
                                         String value) {
        int bytes = value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
        events.printf(Locale.ROOT,
                "{\"event\":\"%s\",\"seq\":%d,\"id\":%d,\"time\":%.9f,\"uuid\":\"%s\",\"ok\":%s,"
                        + "\"lag_ms\":%.4f,\"bytes\":%d}%n",
                type, seq, id, now(), uuid, ok, lag, bytes);
    }

    private synchronized void contentEvent(String type, long seq, String uuid, String value, boolean ok) {
        try {
            byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
            StringBuilder hex = new StringBuilder(64);
            for (byte part : digest) hex.append(String.format(Locale.ROOT, "%02x", part & 255));
            events.printf(Locale.ROOT,
                    "{\"event\":\"%s\",\"seq\":%d,\"id\":%d,\"time\":%.9f,\"uuid\":\"%s\",\"ok\":%s,"
                            + "\"value_bytes\":%d,\"sha256\":\"%s\"}%n",
                    type, seq, id, now(), uuid, ok, bytes.length, hex);
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException("缺少SHA-256算法", failure);
        }
    }

    /** Bridge 在真实处理器执行完后回调；入站服务器连接和出站连接都会经过这里。 */
    @Override
    public void afterMessage(Channel channel, Message message, Message result) {
        if (message instanceof SubscribeResponse) {
            boolean ok = ((SubscribeResponse) message).isSuccess();
            subscribed.set(ok);
            event("subscribe_response", -1, message.getUuid().toString(), ok, 0);
        } else if (message instanceof PutResponse) {
            Long seq = pending.remove(message.getUuid());
            if (seq != null) event("put_response", seq, message.getUuid().toString(),
                    ((PutResponse) message).isSuccess(), 0);
        } else if (message instanceof SyncRequest) {
            SyncRequest request = (SyncRequest) message;
            boolean ok = acceptedSync(result);
            observeContent(request.getValue(), request.getMessageUuid().toString(), ok,
                    payloadSize, payloadSeed, payloadMode);
        } else if (message instanceof DispatchRequest) {
            DispatchRequest request = (DispatchRequest) message;
            boolean ok = result instanceof DispatchResponse && ((DispatchResponse) result).isSuccess();
            observeContent(request.getValue(), request.getMessageUuid().toString(), ok,
                    payloadSize, payloadSeed, payloadMode);
        }
    }

    private static boolean acceptedSync(Message response) {
        if (!(response instanceof SyncResponse)) return false;
        Result result = ((SyncResponse) response).getResult();
        return result == Result.SUCCESS || result == Result.DUPLICATED;
    }

    private void observeContent(String value, String uuid, boolean ok, int size, long seed, String mode) {
        if (!ok) return;
        long seq = -2;
        if (value != null && (value.startsWith("RB1:") || mode.equals("digits"))) {
            try {
                seq = mode.equals("digits") ? Long.parseLong(value.substring(0, 12))
                        : Long.parseLong(value.split(":", 3)[1]);
                valueEvent("receive", seq, uuid, true, 0, value);
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) {
                // 测试头损坏也应留下完整性证据，不中断原业务处理器。
            }
        }
        boolean identical = seq != -2 && makePayload(seq, size, seed, mode).equals(value);
        if (mode.equals("digits") && value != null)
            contentEvent("payload_received", seq, uuid, value, identical);
        if (!identical)
            event("content_mismatch", seq, uuid, false, 0);
    }

    private void loadLittlePrince(String path, int chunkBytes) throws IOException {
        byte[] corpus = Files.readAllBytes(Paths.get(path));
        if (corpus.length == 0) throw new IllegalArgumentException("小王子文本为空");
        List<String> chunks = new ArrayList<>();
        for (int start = 0; start < corpus.length; ) {
            int end = Math.min(start + chunkBytes, corpus.length);
            while (end < corpus.length && (corpus[end] & 0xC0) == 0x80) end--;
            if (end == start) {
                end = Math.min(start + chunkBytes, corpus.length);
                while (end < corpus.length && (corpus[end] & 0xC0) == 0x80) end++;
            }
            chunks.add(new String(corpus, start, end - start, StandardCharsets.UTF_8));
            start = end;
        }
        payloadChunks = chunks.toArray(new String[0]);
        System.out.printf(Locale.ROOT, "Loaded Little Prince corpus: %d bytes, %d chunks, %d byte header%n",
                corpus.length, payloadChunks.length, HEADER_BYTES);
    }

    private String makePayload(long seq, int size, long seed, String mode) {
        String header = mode.equals("digits") ? String.format(Locale.ROOT, "%012d", seq)
                : String.format(Locale.ROOT, "RB1:%012d:", seq);
        if (size < header.length()) throw new IllegalArgumentException("消息长度不足");
        if (mode.equals("little-prince")) {
            if (payloadChunks.length == 0) throw new IllegalStateException("小王子文本尚未加载");
            int index = (int) Math.floorMod(seq, (long) payloadChunks.length);
            return header + payloadChunks[index];
        }
        Random random = new Random(seed + seq);
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder value = new StringBuilder(size).append(header);
        if (mode.equals("structured")) {
            String template = "{\"device\":\"sensor-001\",\"status\":\"normal\",\"temperature\":23,\"region\":\"east\"}|";
            while (value.length() < size) {
                int remaining = size - value.length();
                value.append(template, 0, Math.min(remaining, template.length()));
            }
        } else if (mode.equals("digits")) {
            while (value.length() < size) value.append((char) ('0' + random.nextInt(10)));
        } else if (mode.equals("random")) {
            while (value.length() < size) value.append(chars.charAt(random.nextInt(chars.length())));
        } else throw new IllegalArgumentException("未知载荷模式：" + mode);
        return value.toString();
    }

    private void publish(Channel channel, String app, long seq, int size, long seed, double lag) {
        PutRequest request = new PutRequest();
        request.setUuid(UUID.randomUUID());
        request.setApplicationName(app);
        request.setKey("load");
        request.setValue(makePayload(seq, size, seed, payloadMode));
        pending.put(request.getUuid(), seq);
        valueEvent("send", seq, request.getUuid().toString(), true, lag, request.getValue());
        if (payloadMode.equals("digits"))
            contentEvent("payload_source", seq, request.getUuid().toString(), request.getValue(), true);
        channel.writeAndFlush(request).addListener(future ->
                event("write", seq, request.getUuid().toString(), future.isSuccess(), 0));
    }

    private void run(String[] args) throws Exception {
        String role = args[0], address = args[1], nodesText = args[2], app = args[4];
        int size = Integer.parseInt(args[6]);
        double rate = Double.parseDouble(args[7]), duration = Double.parseDouble(args[8]);
        long seed = Long.parseLong(args[9]);
        payloadSize = size;
        payloadSeed = seed;
        payloadMode = args.length > 11 ? args[11] : "random";
        if (payloadMode.equals("little-prince")) {
            if (args.length <= 12) throw new IllegalArgumentException("缺少小王子文本路径");
            loadLittlePrince(args[12], size - HEADER_BYTES);
        }
        List<NodeMetadata> nodes = new ArrayList<>();
        for (String text : nodesText.split(",")) {
            String[] node = text.split(":");
            nodes.add(new NodeMetadata(Integer.parseInt(node[0]), node[1], Integer.parseInt(node[2])));
        }
        client = new RippleClient(nodes, new HashingBasedSelector(new ModHashing(nodes.size(), 200)),
                Paths.get(args[10]).resolve(role + "-" + id + ".db").toString(), address);
        client.setApiPort(id == 0 ? 15000 : 15000 + id);
        if (!client.start()) throw new IllegalStateException("客户端启动失败");
        Channel channel = client.findOrConnectToServer(app, "load");
        if (channel == null || !channel.isActive()) throw new IllegalStateException("连接服务端失败");
        if (role.equals("subscriber")) {
            client.subscribe(app, "load");
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (System.nanoTime() < deadline && !subscribed.get()) Thread.sleep(20);
            if (!subscribed.get()) throw new IllegalStateException("订阅未收到成功响应");
        }
        Files.write(root.resolve(role + "-" + id + ".ready"), new byte[]{1});
        if (role.equals("publisher")) {
            while (!Files.exists(root.resolve("start")) && !Files.exists(root.resolve("stop"))) {
                Path probe = root.resolve("probe");
                if (Files.exists(probe)) {
                    publish(channel, app, -1, size, seed, 0);
                    Files.deleteIfExists(probe);
                }
                Thread.sleep(20);
            }
            if (!Files.exists(root.resolve("stop"))) {
                event("load_start", -1, "", true, 0);
                long begin = System.nanoTime(), end = begin + (long) (duration * 1e9);
                long next = begin;
                long planned = (long) Math.ceil(rate * duration);
                for (long seq = 0; seq < planned; seq++) {
                    long current = System.nanoTime();
                    if (current < next) TimeUnit.NANOSECONDS.sleep(next - current);
                    current = System.nanoTime();
                    if (current >= end || Files.exists(root.resolve("stop"))) break;
                    if (!channel.isActive()) throw new IllegalStateException("发送连接中断");
                    double lag = Math.max(0, current - (begin + (long) (seq * 1e9 / rate))) / 1e6;
                    publish(channel, app, seq, size, seed, lag);
                    // 不用无上限突发追赶已经错过的调度时隙。
                    next = Math.max(next + (long) (1e9 / rate), current + (long) (1e9 / rate));
                }
                long remaining = end - System.nanoTime();
                if (remaining > 0) TimeUnit.NANOSECONDS.sleep(remaining);
                event("load_end", -1, "", true, 0);
                Files.write(root.resolve("publisher.sent"), new byte[]{1});
            }
        }
        while (!Files.exists(root.resolve("stop"))) {
            Thread.sleep(20);
        }
    }

    public static void main(String[] args) throws Exception {
        Driver driver = new Driver(Paths.get(args[3]), Integer.parseInt(args[5]), args[0]);
        int status = 0;
        try {
            driver.run(args);
        } catch (Throwable failure) {
            status = 1;
            driver.event("error", -1, "", false, 0);
            failure.printStackTrace();
        } finally {
            driver.events.close();
            if (driver.client != null) driver.client.stop();
        }
        System.exit(status);
    }
}
