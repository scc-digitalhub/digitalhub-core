// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { ChipField, useTranslate } from 'react-admin';
import {
    Alert,
    Box,
    CardActionArea,
    CardContent,
    Stack,
    Typography,
} from '@mui/material';
import { StyledTemplate } from '@digitalhub/console/common/theme/StyledTemplate';
import { LabelsField } from '@digitalhub/console/common/components/fields/LabelsField';
import { shorten } from '@digitalhub/console/common/utils/helpers';
import { useExternalCard } from '@digitalhub/console/features/external';

/** fields of the record sets: the columns of a table */
const countFields = (descriptor?: Record<string, any>) =>
    [descriptor?.recordSet ?? []]
        .flat()
        .reduce((n: number, rs: any) => n + [rs?.field ?? []].flat().length, 0);

/**
 * Part of the package: what it becomes once imported, name, size and shape
 * of the data, labels and description.
 */
export const DatasetCard = () => {
    const translate = useTranslate();
    const { item, isSelected, select } = useExternalCard();
    if (!item) return null;

    const descriptor = item.status?.descriptor;
    const records = descriptor?.numberOfRecords;
    const fields = countFields(descriptor);

    return (
        <StyledTemplate
            className={isSelected ? 'selected' : ''}
            elevation={0}
            sx={{
                height: '100%',
                borderRadius: 1,
                border: '1px solid',
                borderColor: isSelected ? 'primary.main' : 'divider',
            }}
        >
            <CardActionArea onClick={select} sx={{ height: '100%' }}>
                <CardContent sx={{ p: 2, minWidth: 0 }}>
                    <Stack direction="row" spacing={1} mb={1}>
                        <ChipField
                            source="resourceName"
                            size="small"
                            color="primary"
                            variant="outlined"
                        />
                        <ChipField
                            source="kind"
                            size="small"
                            color="secondary"
                            variant="outlined"
                        />
                    </Stack>
                    <Box
                        sx={{ display: 'flex', gap: 1, alignItems: 'baseline' }}
                    >
                        <Typography
                            sx={{
                                color: 'primary.main',
                                fontWeight: 'bold',
                                overflowWrap: 'anywhere',
                            }}
                        >
                            {item.metadata?.name ?? item.name}
                        </Typography>
                        {item.metadata?.version && (
                            <Typography
                                variant="caption"
                                color="text.secondary"
                            >
                                v{item.metadata.version}
                            </Typography>
                        )}
                    </Box>
                    <Typography
                        variant="body2"
                        color="text.secondary"
                        sx={{ mb: 1 }}
                    >
                        {[
                            item.name,
                            records != null &&
                                translate('datapackage.records', {
                                    smart_count: records,
                                }),
                            fields > 0 &&
                                translate('datapackage.fields_count', {
                                    smart_count: fields,
                                }),
                        ]
                            .filter(Boolean)
                            .join(' · ')}
                    </Typography>
                    {item.status?.error && (
                        <Alert severity="warning" sx={{ mb: 1 }}>
                            {translate('datapackage.errors.part', {
                                error: item.status.error,
                            })}
                        </Alert>
                    )}
                    {!!item.metadata?.labels?.length && (
                        <Box sx={{ mb: 1 }}>
                            <LabelsField
                                source="metadata.labels"
                                size="small"
                            />
                        </Box>
                    )}
                    {item.metadata?.description && (
                        <Typography variant="body2">
                            {shorten(item.metadata.description, 230)}
                        </Typography>
                    )}
                </CardContent>
            </CardActionArea>
        </StyledTemplate>
    );
};
