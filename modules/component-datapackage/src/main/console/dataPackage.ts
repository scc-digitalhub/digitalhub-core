// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import type {
    ExternalItem,
    FetchJson,
} from '@digitalhub/console/features/external';

/**
 * THF data package (D2.3) read by the browser: the package descriptor and
 * its parts, as items of an external source.
 * TODO: read through core once it exposes the data package.
 */

const DESCRIPTOR = 'datapackage.json';

/** a package url points to the descriptor or to its folder (D2.3 §1.1) */
export const descriptorUrl = (url: string): string =>
    url.endsWith('.json') ? url : `${url.replace(/\/?$/, '/')}${DESCRIPTOR}`;

const asArray = <T>(value: T | T[] | undefined | null): T[] =>
    value == null ? [] : Array.isArray(value) ? value : [value];

/** last segment of an IRI, ex. `https://example.org/thf/full/observations` → `observations` */
export const localName = (iri: string): string =>
    iri
        .replace(/[/#]+$/, '')
        .split(/[/#]/)
        .pop() ?? iri;

/** entity name as accepted by core: letters, digits, `-` and `_` */
const toName = (value: string): string =>
    value
        .toLowerCase()
        .replace(/[^a-z0-9_-]+/g, '-')
        .replace(/^-+|-+$/g, '');

/**
 * Resource and kind of a part, from its `@type` (D2.3 §1.1: thf:Model,
 * sc:Dataset, thf:DataItem, ...). The first match wins.
 */
export const PART_TYPES: {
    types: string[];
    resourceName: string;
    kind: string;
}[] = [
    { types: ['thf:Model', 'Model'], resourceName: 'models', kind: 'model' },
    {
        types: ['thf:Artifact', 'Artifact'],
        resourceName: 'artifacts',
        kind: 'artifact',
    },
    {
        types: ['thf:DataItem', 'DataItem', 'sc:Dataset', 'Dataset'],
        resourceName: 'dataitems',
        kind: 'croissant',
    },
];

const partType = (types: string[]) =>
    PART_TYPES.find(t => t.types.some(type => types.includes(type)));

/** `key:value` labels, filterable in the explorer, from the main metadata */
const labelsOf = (descriptor: Record<string, any>): string[] => [
    ...asArray<string>(descriptor.keyword),
    ...(descriptor.accessRights ? [`access:${descriptor.accessRights}`] : []),
    ...(descriptor.semanticDomain
        ? [`domain:${descriptor.semanticDomain}`]
        : []),
    ...asArray<any>(descriptor.distribution)
        .map(d => d?.encodingFormat)
        .filter(Boolean)
        .map(format => `format:${format}`),
];

/**
 * Item of a part: the part as listed in `hasPart` plus its descriptor, when
 * it could be read. The descriptor is kept whole in the status, for the
 * detail; `spec.path` is the descriptor url, as Croissant readers expect.
 */
export const partToItem = (
    part: Record<string, any>,
    baseUrl: string,
    descriptor?: Record<string, any>,
    error?: string
): ExternalItem => {
    const iri: string = part['@id'] ?? descriptor?.['@id'] ?? part.contentUrl;
    const id = toName(localName(iri));
    const types = asArray<string>(part['@type'] ?? descriptor?.['@type']);
    const target = partType(types);

    return {
        id,
        name: id,
        kind: target?.kind ?? 'unknown',
        // without a resource the part can not be imported
        resourceName: target?.resourceName,
        metadata: {
            name: descriptor?.name ?? descriptor?.title ?? id,
            description: descriptor?.description,
            version: descriptor?.version,
            labels: descriptor ? labelsOf(descriptor) : [],
        },
        spec: { path: new URL(part.contentUrl, baseUrl).toString() },
        status: { iri, descriptor, error },
    };
};

export interface LoadedDataPackage {
    url: string;
    descriptor: Record<string, any>;
    items: ExternalItem[];
}

/**
 * Package descriptor and its parts. A part that can not be read is still
 * listed, with the error in its status: the package stays browsable.
 */
export const loadDataPackage = async (
    url: string,
    fetchJson: FetchJson
): Promise<LoadedDataPackage> => {
    const base = descriptorUrl(url);
    const descriptor = await fetchJson(base);
    const items = await Promise.all(
        asArray<Record<string, any>>(descriptor?.hasPart).map(async part => {
            try {
                const partUrl = new URL(part.contentUrl, base).toString();
                return partToItem(part, base, await fetchJson(partUrl));
            } catch (err: any) {
                return partToItem(
                    part,
                    base,
                    undefined,
                    err?.message ?? 'Error'
                );
            }
        })
    );
    return { url: base, descriptor, items };
};

/**
 * Entity created in the project by the import of an item: name, kind,
 * descriptive metadata and the path of the part descriptor. The descriptor
 * itself stays where it is: readers open it from the path.
 */
export const toEntity = (item: ExternalItem, project: string) => ({
    project,
    name: item.name,
    kind: item.kind,
    metadata: {
        name: item.metadata?.name,
        description: item.metadata?.description,
        version: item.metadata?.version,
        labels: item.metadata?.labels ?? [],
    },
    spec: { path: item.spec?.path },
});
