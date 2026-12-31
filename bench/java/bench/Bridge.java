package bench;

import io.netty.channel.Channel;
import ripple.common.tcp.Message;

/**
 * 观测桥：由测试专用 ClientChannelInitializer 在真实处理器执行完后回调。
 * 只在外部测试 driver 的 JVM 中设置监听器；Ripple 发行包本身不包含该类。
 */
public final class Bridge {
    public interface Listener {
        void afterMessage(Channel channel, Message message, Message result);
    }

    public static volatile Listener listener;

    private Bridge() {
    }

    public static void afterMessage(Channel channel, Message message, Message result) {
        Listener current = listener;
        if (current != null) current.afterMessage(channel, message, result);
    }
}
