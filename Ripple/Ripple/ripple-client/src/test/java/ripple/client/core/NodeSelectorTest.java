package ripple.client.core;

import org.junit.Test;
import ripple.common.entity.NodeMetadata;
import ripple.common.hashing.Hashing;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.*;

public class NodeSelectorTest {
    private final NodeMetadata a = new NodeMetadata(1, "localhost", 8001);
    private final NodeMetadata b = new NodeMetadata(2, "localhost", 8002);
    private final NodeMetadata c = new NodeMetadata(3, "localhost", 8003);
    private final NodeMetadata d = new NodeMetadata(4, "localhost", 8004);
    private final List<NodeMetadata> candidates = Arrays.asList(a, b, c, d);
    private final Hashing fixedHashing = (app, key, nodes) -> nodes;

    @Test
    public void plainHashingKeepsAllCandidatesAndDoesNotReadCpu() {
        HashingBasedSelector selector = new HashingBasedSelector(fixedHashing);
        assertSame(candidates, selector.eligibleCandidates(candidates, node -> {
            throw new AssertionError("Plain hashing does not need CPU readings");
        }));
        assertTrue(candidates.contains(selector.selectNodeToConnect("app", "key", candidates)));
    }

    @Test
    public void onlyAnOverloadedMainNodeOpensBackupCandidates() {
        LoadBalancedSelector selector = new LoadBalancedSelector(fixedHashing, 0.5, 0.8);
        List<NodeMetadata> mainNodes = Arrays.asList(a, b);
        assertEquals(mainNodes, selector.eligibleCandidates(candidates, node -> null));
        assertEquals(mainNodes, selector.eligibleCandidates(candidates, node -> 0.7));
        assertEquals(mainNodes, selector.eligibleCandidates(candidates, node -> 0.8));
        assertEquals(mainNodes, selector.eligibleCandidates(candidates, node -> c.equals(node) ? 0.9 : 0.7));
        assertSame(candidates, selector.eligibleCandidates(candidates, node -> b.equals(node) ? 0.9 : 0.7));
    }

    @Test
    public void loadBalancingWorksWithOnlyOneCandidate() {
        LoadBalancedSelector selector = new LoadBalancedSelector(fixedHashing, 0.5, 0.8);
        List<NodeMetadata> onlyNode = Collections.singletonList(a);
        assertSame(a, selector.selectNodeToConnect("app", "key", onlyNode));
        assertSame(a, selector.resolveNode("app", "key", onlyNode, null, node -> 0.9));
    }

    @Test
    public void multipleCandidatesKeepMainAndBackupNodesAtRatioBoundaries() {
        LoadBalancedSelector noRequestedBackups = new LoadBalancedSelector(fixedHashing, 0, 0.8);
        LoadBalancedSelector allRequestedBackups = new LoadBalancedSelector(fixedHashing, 1, 0.8);
        assertEquals(Arrays.asList(a, b, c), noRequestedBackups.eligibleCandidates(candidates, node -> null));
        assertEquals(Collections.singletonList(a), allRequestedBackups.eligibleCandidates(candidates, node -> null));
    }

    @Test
    public void bothHashingStrategiesReportAnEmptyCandidateListClearly() {
        List<NodeMetadata> empty = Collections.emptyList();
        for (NodeSelector selector : Arrays.asList(new HashingBasedSelector(fixedHashing),
                new LoadBalancedSelector(fixedHashing, 0.5, 0.8))) {
            IllegalStateException error = assertThrows(IllegalStateException.class,
                    () -> selector.selectNodeToConnect("app", "key", empty));
            assertEquals("No eligible server nodes for application app, key key", error.getMessage());
        }
    }
}
