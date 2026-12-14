// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { useMemo } from 'react';
import { useCreate, useGetOne, useNotify, useRedirect } from 'react-admin';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useRootSelector } from '@dslab/ra-root-selector';
import {
    ExternalItem,
    ExternalSourceProvider,
    useExternalApiFetch,
} from '@digitalhub/console/features/external';
import { loadDataPackage, toEntity } from './dataPackage';

export const SOURCE_ID = 'datapackage';

// TODO: the package url will be a project property (or extension), not yet
// in the project model: align the name once it exists, then drop the example
const DATAPACKAGE_URL_PROPERTY = 'datapackage_url';
const EXAMPLE_URL = 'http://localhost:8090/full/';

/** Url of the data package of the current project. */
export const useDatapackageUrl = (): string => {
    const { root } = useRootSelector();
    const { data: project } = useGetOne(
        'projects',
        { id: root },
        { enabled: !!root }
    );

    return project?.spec?.[DATAPACKAGE_URL_PROPERTY] || EXAMPLE_URL;
};

const packageKey = (url: string) => [SOURCE_ID, url];

/**
 * The package, read once: its descriptor (overview) and its parts
 * (contents). Shared by the page and the source.
 */
export const useDataPackage = (url: string) => {
    const fetchJson = useExternalApiFetch();

    return useQuery({
        queryKey: packageKey(url),
        queryFn: () => loadDataPackage(url, fetchJson),
    });
};

/**
 * The parts of the package as an external source, from the package already
 * read by `useDataPackage` (or read now). Parts are listed whole: no remote
 * search, no detail call.
 */
export const useDatapackageSource = (url: string): ExternalSourceProvider => {
    const fetchJson = useExternalApiFetch();
    const queryClient = useQueryClient();

    return useMemo(
        () => ({
            id: SOURCE_ID,
            key: `${SOURCE_ID}:${url}`,
            list: async () =>
                (
                    await queryClient.ensureQueryData({
                        queryKey: packageKey(url),
                        queryFn: () => loadDataPackage(url, fetchJson),
                    })
                ).items,
        }),
        [url, fetchJson, queryClient]
    );
};

/**
 * Import of a part into the current project: the entity points to the part
 * descriptor (`toEntity`). Notifies the outcome and shows the list of the
 * created resource.
 */
export const useDatapackageImport = () => {
    const { root } = useRootSelector();
    const [create, { isPending }] = useCreate();
    const notify = useNotify();
    const redirect = useRedirect();

    const importItem = (item: ExternalItem) => {
        const resource = item.resourceName;
        if (!resource) return;
        create(
            resource,
            { data: toEntity(item, root || ''), meta: { root } },
            {
                onSuccess: () => {
                    notify('pages.datapackage.add_direct_success', {
                        type: 'info',
                    });
                    redirect('list', resource);
                },
                onError: (error: any) =>
                    notify('pages.datapackage.add_direct_error', {
                        type: 'error',
                        messageArgs: { error: error?.message || 'Error' },
                    }),
            }
        );
    };

    return { importItem, isPending };
};
