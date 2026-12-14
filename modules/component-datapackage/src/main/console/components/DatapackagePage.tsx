// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { LoadingIndicator, useTranslate } from 'react-admin';
import { useSearchParams } from 'react-router';
import { Alert, Box, Container, Tab, Tabs } from '@mui/material';
import Inventory2Icon from '@mui/icons-material/Inventory2';
import { PageTitle } from '@digitalhub/console/common/components/layout/PageTitle';
import { FlatCard } from '@digitalhub/console/common/components/layout/FlatCard';
import { useDataPackage, useDatapackageUrl } from '../useDatapackage';
import { PackageOverview } from './PackageOverview';
import { PackageContents } from './PackageContents';

export const DatapackageIcon = Inventory2Icon;

/**
 * Data package of the project: an overview of the package and its parts,
 * browsed and imported as in the hub.
 */
export const DatapackagePage = () => {
    const translate = useTranslate();
    const url = useDatapackageUrl();
    const { data, isPending, error } = useDataPackage(url);
    const pkg = data?.descriptor;

    // the tab lives in the url: reload and back keep it
    const [params, setParams] = useSearchParams();
    const tab = params.get('tab') === 'contents' ? 'contents' : 'overview';

    return (
        <Container maxWidth={false} sx={{ pb: 2 }}>
            <PageTitle
                text={pkg?.title ?? translate('pages.datapackage.title')}
                secondaryText={url}
                icon={<DatapackageIcon fontSize="large" />}
            />
            <FlatCard sx={{ p: 2 }}>
                <Tabs
                    value={tab}
                    onChange={(_, value) =>
                        setParams({ tab: value }, { replace: true })
                    }
                >
                    <Tab
                        value="overview"
                        label={translate('datapackage.tabs.overview')}
                    />
                    <Tab
                        value="contents"
                        label={translate('datapackage.tabs.contents')}
                    />
                </Tabs>
                <Box sx={{ pt: 3 }}>
                    {error && (
                        <Alert severity="error" sx={{ mb: 2 }}>
                            {translate('datapackage.errors.load', {
                                error: (error as Error).message,
                            })}
                        </Alert>
                    )}
                    {tab === 'overview' ? (
                        isPending ? (
                            <LoadingIndicator />
                        ) : (
                            pkg && <PackageOverview pkg={pkg} />
                        )
                    ) : (
                        <PackageContents url={url} />
                    )}
                </Box>
            </FlatCard>
        </Container>
    );
};
