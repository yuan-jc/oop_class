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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ripple.common.entity.NodeMetadata;
import ripple.common.hashing.Hashing;

import java.util.List;
import java.util.function.Function;

/**
 * @author Zhen Tang
 */
public class LoadBalancedSelector extends AbstractHashingNodeSelector {
    private static final Logger LOGGER = LoggerFactory.getLogger(LoadBalancedSelector.class);
    private final double backupRatio;
    private final double cpuThreshold;

    public double getBackupRatio() {
        return backupRatio;
    }

    public double getCpuThreshold() {
        return cpuThreshold;
    }

    public LoadBalancedSelector(Hashing hashing, double backupRatio, double cpuThreshold) {
        super(hashing);
        this.backupRatio = backupRatio;
        this.cpuThreshold = cpuThreshold;
    }

    @Override
    protected boolean shouldReuseCachedNode(NodeMetadata cachedNode, Function<NodeMetadata, Double> cpuUsage) {
        return !this.isOverloaded(cachedNode, cpuUsage);
    }

    @Override
    protected List<NodeMetadata> eligibleCandidates(List<NodeMetadata> candidates,
                                                     Function<NodeMetadata, Double> cpuUsage) {
        int size = candidates.size();
        if (size <= 1) {
            return candidates;
        }
        // With multiple candidates, keep at least one main node and one backup node.
        int mainCount = Math.max(1, Math.min(size - 1, (int) Math.ceil(size * (1 - this.backupRatio))));
        List<NodeMetadata> mainNodes = candidates.subList(0, mainCount);
        for (NodeMetadata node : mainNodes) {
            if (this.isOverloaded(node, cpuUsage)) {
                LOGGER.info("[LoadBalancedSelector] Server {} is overloaded. Enabling backup nodes.", node.getId());
                return candidates;
            }
        }
        return mainNodes;
    }

    private boolean isOverloaded(NodeMetadata node, Function<NodeMetadata, Double> cpuUsage) {
        Double usage = cpuUsage.apply(node);
        return usage != null && usage > this.cpuThreshold;
    }
}
