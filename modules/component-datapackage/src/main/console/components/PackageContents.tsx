// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import {
    Button,
    ChipField,
    FilterForm,
    RecordContextProvider,
    SelectArrayInput,
    SimpleShowLayout,
    TextField,
    TextInput,
    TopToolbar,
    useTranslate,
} from 'react-admin';
import { Alert, Box, Divider, Grid, Stack, Typography } from '@mui/material';
import ArrowBackIcon from '@mui/icons-material/ArrowBack';
import { GridList } from '@digitalhub/console/common/components/layout/GridList';
import { Empty } from '@digitalhub/console/common/components/layout/Empty';
import { LabelsField } from '@digitalhub/console/common/components/fields/LabelsField';
import {
    SELECT_ARRAY_FILTER_PROPS,
    displayName,
    ExternalItem,
    ExternalSourceBase,
    useExternalLabelFilters,
    useExternalSource,
    useExternalTypeChoices,
} from '@digitalhub/console/features/external';
import { useDatapackageSource } from '../useDatapackage';
import { DatasetCard } from './DatasetCard';
import { JsonLdView } from './JsonLdView';
import { DatapackageImportButton } from './DatapackageImportButton';
import { descriptorRenderers } from './renderers';

/**
 * Parts of the package, browsed as an external source: the list with its
 * filters, or the selected part with its import.
 */
export const PackageContents = ({ url }: { url: string }) => (
    <ExternalSourceBase provider={useDatapackageSource(url)}>
        <PartsExplorer />
    </ExternalSourceBase>
);

const PartsExplorer = () => {
    const { selected, setSelected } = useExternalSource();

    return selected ? (
        <>
            <TopToolbar>
                <Button
                    size="small"
                    label="ra.action.back"
                    onClick={() => setSelected(null)}
                >
                    <ArrowBackIcon fontSize="small" />
                </Button>
                <DatapackageImportButton
                    item={selected}
                    sx={{ marginLeft: 'auto' }}
                />
            </TopToolbar>
            <PartView item={selected} />
        </>
    ) : (
        <PartsList />
    );
};

const PartsList = () => {
    const translate = useTranslate();
    const types = useExternalTypeChoices();
    const labels = useExternalLabelFilters();

    const filters = [
        <TextInput
            key="q"
            source="q"
            label={translate('pages.datapackage.search.title')}
            alwaysOn
            resettable
            helperText={false}
        />,
        ...(types.length > 0
            ? [
                  <SelectArrayInput
                      key="resourceName"
                      source="resourceName"
                      label={translate('pages.datapackage.resource_type')}
                      choices={types}
                      {...SELECT_ARRAY_FILTER_PROPS}
                  />,
              ]
            : []),
        ...labels,
    ];

    return (
        <Box>
            <Box sx={{ mb: 2 }}>
                <FilterForm filters={filters} />
            </Box>
            <GridList
                spacing={2}
                linkType={false}
                component={<Grid size={{ xs: 12, md: 6 }} />}
                empty={<Empty resource="datapackage" hasCreate={false} />}
            >
                <DatasetCard />
            </GridList>
        </Box>
    );
};

/** the part: type, name, description, version, labels, then its descriptor */
const PartView = ({ item }: { item: ExternalItem }) => (
    <RecordContextProvider value={item}>
        <Stack spacing={2} sx={{ minWidth: 0 }}>
            <Stack direction="row" spacing={1}>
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
            <Typography
                variant="h5"
                sx={{
                    color: 'primary.main',
                    fontWeight: 'bold',
                    overflowWrap: 'anywhere',
                }}
            >
                {displayName(item)}
            </Typography>
            <SimpleShowLayout sx={{ p: 0 }}>
                <TextField
                    source="metadata.description"
                    label="fields.description.title"
                    emptyText="-"
                />
                <TextField
                    source="metadata.version"
                    label="fields.version.title"
                    emptyText="-"
                />
                <LabelsField
                    source="metadata.labels"
                    label="fields.labels.title"
                    size="small"
                />
            </SimpleShowLayout>
            <Divider />
            <PartDetail item={item} />
        </Stack>
    </RecordContextProvider>
);

/** the whole part descriptor, whatever its blocks */
const PartDetail = ({ item }: { item: ExternalItem }) => {
    const translate = useTranslate();

    if (item.status?.error) {
        return (
            <Alert severity="warning">
                {translate('datapackage.errors.part', {
                    error: item.status.error,
                })}
            </Alert>
        );
    }
    return item.status?.descriptor ? (
        <JsonLdView
            value={item.status.descriptor}
            omit={['name', 'description']}
            renderers={descriptorRenderers}
        />
    ) : null;
};
