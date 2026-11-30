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
import java.util.function.Function;

/**
 * @author Zhen Tang
 */
public class HashingBasedSelector extends AbstractHashingNodeSelector {
    public HashingBasedSelector(Hashing hashing) {
        super(hashing);
    }

    @Override
    protected List<NodeMetadata> eligibleCandidates(List<NodeMetadata> candidates,
                                                     Function<NodeMetadata, Double> cpuUsage) {
        return candidates;
    }
}
