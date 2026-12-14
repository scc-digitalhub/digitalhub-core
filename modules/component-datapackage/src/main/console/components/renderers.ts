// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import type { JsonRenderers } from './JsonLdView';
import { DistributionView } from './DistributionView';
import { RecordSetView } from './RecordSetView';
import { SensitivityView } from './SensitivityView';

/**
 * Views of the D2.3 blocks the console knows: any other block (and any
 * extension) keeps the generic view.
 */
export const descriptorRenderers: JsonRenderers = {
    sensitivity: SensitivityView,
    distribution: DistributionView,
    recordSet: RecordSetView,
};
