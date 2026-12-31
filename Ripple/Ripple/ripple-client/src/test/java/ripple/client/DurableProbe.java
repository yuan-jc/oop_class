package ripple.client;

import ripple.common.entity.NodeMetadata;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Collections;

/** Local integration driver for scripts/test-durable.py. */
public final class DurableProbe {
    public static void main(String[] args) throws Exception {
        NodeMetadata node = new NodeMetadata(1, "127.0.0.1", Integer.parseInt(args[0]));
        RippleClient client = new RippleClient(Collections.singletonList(node), (a,k,n) -> node, "C.sqlite", "127.0.0.1");
        client.setApiPort(Integer.parseInt(args[1]));
        if (!client.start()) throw new IllegalStateException("client startup");
        System.out.println("PROBE READY");
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String value;
        while ((value = in.readLine()) != null) client.put("demo", "theme", value);
        System.exit(0);
    }
}
