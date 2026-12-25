package ripple.server.tcp.delivery;

import java.util.*;
import ripple.common.config.RippleConfig;

/** Immutable protocol boundary: one name and one unsigned byte ID per registered family. */
public final class DeliveryProtocols {
    private static final DeliveryProtocols DEFAULTS = new DeliveryProtocols(Arrays.asList(
            new UnorderedDeliveryProtocolFactory(), new OrderedDeliveryProtocolFactory(),
            new KeyOrderedDeliveryProtocolFactory()));
    private final Map<String, DeliveryProtocolFactory> names = new LinkedHashMap<>();
    private final Map<Integer, DeliveryProtocolFactory> ids = new LinkedHashMap<>();

    public DeliveryProtocols(Collection<? extends DeliveryProtocolFactory> factories) {
        for (DeliveryProtocolFactory factory : factories) {
            String name = factory.mode();
            int id = factory.wireId();
            if (name == null || name.isEmpty() || !name.equals(name.trim()) || id < 0 || id > 255
                    || names.containsKey(name) || ids.containsKey(id))
                throw new IllegalArgumentException("Duplicate or invalid delivery protocol: " + name + "/" + id);
            names.put(name, factory); ids.put(id, factory);
        }
    }
    public static DeliveryProtocols defaults() { return DEFAULTS; }
    public DeliveryProtocolFactory named(String name) {
        DeliveryProtocolFactory factory = names.get(name);
        if (factory == null) throw new IllegalArgumentException("Unknown delivery mode: " + name);
        return factory;
    }
    public DeliveryProtocolFactory byId(int id) {
        DeliveryProtocolFactory factory = ids.get(id);
        if (factory == null) throw new IllegalArgumentException("Unknown delivery protocol ID: " + id);
        return factory;
    }
    public Collection<DeliveryProtocolFactory> factories() { return Collections.unmodifiableCollection(ids.values()); }
    public DeliveryProtocolFactory select(String system, String environment, String property) {
        String name = system != null ? system : environment != null ? environment : property;
        return named(name == null ? "unordered" : name.trim());
    }
    public DeliveryProtocolFactory configuredDefault() {
        return select(System.getProperty("ripple.delivery.mode"), System.getenv("RIPPLE_DELIVERY_MODE"),
                RippleConfig.get("ripple.delivery.mode", "unordered"));
    }
    public DeliveryProtocolFactory configured(int peer) {
        String override = RippleConfig.get("ripple.delivery.peer." + peer, null);
        return override == null ? configuredDefault() : select(override, null, null);
    }
}
