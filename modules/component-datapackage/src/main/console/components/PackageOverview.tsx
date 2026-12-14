// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { useTranslate } from 'react-admin';
import { Box, Stack, Typography } from '@mui/material';
import { JsonLdView } from './JsonLdView';
import { SensitivityView } from './SensitivityView';
import { descriptorRenderers } from './renderers';

/** keys shown in the header, or in the other tab (`hasPart`) */
const SHOWN = ['title', 'description', 'version', 'sensitivity', 'hasPart'];

/**
 * Package at a glance: the mandatory identification (D2.3 §1.1) and the
 * sensitivity on top, then every other block of the descriptor.
 */
export const PackageOverview = ({ pkg }: { pkg: Record<string, any> }) => {
    const translate = useTranslate();
    return (
        <Stack spacing={3}>
            <Box>
                <Typography variant="h5" sx={{ fontWeight: 'bold' }}>
                    {pkg.title}
                    {pkg.version && (
                        <Typography
                            component="span"
                            color="text.secondary"
                            sx={{ ml: 1 }}
                        >
                            v{pkg.version}
                        </Typography>
                    )}
                </Typography>
                {pkg.description && (
                    <Typography sx={{ mt: 1 }}>{pkg.description}</Typography>
                )}
            </Box>

            {pkg.sensitivity && (
                <Box
                    sx={{
                        border: 1,
                        borderColor: 'divider',
                        borderRadius: 1,
                        p: 2,
                    }}
                >
                    <Typography sx={{ fontWeight: 'bold', mb: 1 }}>
                        {translate('datapackage.sensitivity')}
                    </Typography>
                    <SensitivityView value={pkg.sensitivity} />
                </Box>
            )}

            <JsonLdView
                value={pkg}
                omit={SHOWN}
                renderers={descriptorRenderers}
            />
        </Stack>
    );
};
