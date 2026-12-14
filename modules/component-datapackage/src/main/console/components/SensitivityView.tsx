// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { useTranslate } from 'react-admin';
import { Chip, ChipProps, Stack } from '@mui/material';
import { JsonValue } from './JsonLdView';

/** keys drawn as chips, the others stay generic */
const SHOWN = [
    'sensitivityLevel',
    'accessTier',
    'dataCategory',
    'specialCategories',
];

/** L0-public … L4-highly-restricted (D2.3 §1.1.1) */
export const levelColor = (level?: string): ChipProps['color'] => {
    const n = Number(level?.match(/^L(\d)/)?.[1]);
    if (Number.isNaN(n)) return 'default';
    return n === 0
        ? 'success'
        : n === 1
          ? 'info'
          : n === 2
            ? 'warning'
            : 'error';
};

const asList = (value: unknown): string[] =>
    value == null ? [] : ([] as unknown[]).concat(value).map(String);

/**
 * Sensitivity of a package or of a part: level, access tier and categories
 * at a glance, then any other key (re-identification risk, conditions…).
 */
export const SensitivityView = ({ value }: { value: Record<string, any> }) => {
    const translate = useTranslate();
    if (!value || typeof value !== 'object') return null;

    const tags = [
        ...asList(value.dataCategory),
        ...asList(value.specialCategories),
    ];
    const rest = Object.fromEntries(
        Object.entries(value).filter(([key]) => !SHOWN.includes(key))
    );

    return (
        <Stack spacing={2}>
            <Stack
                direction="row"
                sx={{ flexWrap: 'wrap', gap: 1, alignItems: 'center' }}
            >
                {value.sensitivityLevel && (
                    <Chip
                        label={value.sensitivityLevel}
                        color={levelColor(value.sensitivityLevel)}
                    />
                )}
                {value.accessTier && (
                    <Chip
                        variant="outlined"
                        label={`${translate('datapackage.access')}: ${
                            value.accessTier
                        }`}
                    />
                )}
                {tags.map(tag => (
                    <Chip key={tag} size="small" label={tag} />
                ))}
            </Stack>
            {Object.keys(rest).length > 0 && <JsonValue value={rest} />}
        </Stack>
    );
};
