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

import java.util.List;
import java.util.function.Function;

/**
 * @author Zhen Tang
 */
@FunctionalInterface
public interface NodeSelector {
    NodeMetadata selectNodeToConnect(String applicationName, String key, List<NodeMetadata> nodeList);

    /** Resolves a non-null target. A null CPU reading means no sample is available. */
    default NodeMetadata resolveNode(String applicationName, String key, List<NodeMetadata> nodeList,
                                     NodeMetadata cachedNode, Function<NodeMetadata, Double> cpuUsage) {
        return cachedNode != null ? cachedNode : this.selectNodeToConnect(applicationName, key, nodeList);
    }
}
