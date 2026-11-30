// Copyright (c) 2023 Institute of Software, Chinese Academy of Sciences
// Ripple is licensed under Mulan PSL v2.
// You can use this software according to the terms and conditions of the Mulan PSL v2.
// You may obtain a copy of Mulan PSL v2 at:
//          http://license.coscl.org.cn/MulanPSL2
// THIS SOFTWARE IS PROVIDED ON AN "AS IS" BASIS, WITHOUT WARRANTIES OF ANY KIND,
// EITHER EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO NON-INFRINGEMENT,
// MERCHANTABILITY OR FIT FOR A PARTICULAR PURPOSE.
// See the Mulan PSL v2 for more details.

package ripple.client.core;

import ripple.common.entity.NodeMetadata;
import ripple.common.hashing.Hashing;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Function;

public abstract class AbstractHashingNodeSelector implements NodeSelector {
    private final Hashing hashing;

    protected AbstractHashingNodeSelector(Hashing hashing) {
        this.hashing = Objects.requireNonNull(hashing, "hashing");
    }

    public Hashing getHashing() {
        return this.hashing;
    }

    @Override
    public final NodeMetadata selectNodeToConnect(String applicationName, String key, List<NodeMetadata> nodeList) {
        return this.resolveNode(applicationName, key, nodeList, null, node -> null);
    }

    @Override
    public final NodeMetadata resolveNode(String applicationName, String key, List<NodeMetadata> nodeList,
                                           NodeMetadata cachedNode, Function<NodeMetadata, Double> cpuUsage) {
        if (cachedNode != null && this.shouldReuseCachedNode(cachedNode, cpuUsage)) {
            return cachedNode;
        }
        List<NodeMetadata> candidates = this.hashing.hashing(applicationName, key, nodeList);
        List<NodeMetadata> eligible = this.eligibleCandidates(candidates, cpuUsage);
        if (eligible.isEmpty()) {
            throw new IllegalStateException("No eligible server nodes for application " + applicationName + ", key " + key);
        }
        return eligible.get(ThreadLocalRandom.current().nextInt(eligible.size()));
    }

    protected boolean shouldReuseCachedNode(NodeMetadata cachedNode, Function<NodeMetadata, Double> cpuUsage) {
        return true;
    }

    protected abstract List<NodeMetadata> eligibleCandidates(List<NodeMetadata> candidates,
                                                              Function<NodeMetadata, Double> cpuUsage);
}
