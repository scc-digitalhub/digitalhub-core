// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { describe, expect, it, vi } from 'vitest';
import {
    descriptorUrl,
    loadDataPackage,
    localName,
    partToItem,
    toEntity,
} from '../../main/console/dataPackage';
import pkg from './fixtures/full/datapackage.json';
import observations from './fixtures/full/observations.json';
import participants from './fixtures/full/participants.json';
import minimalPkg from './fixtures/minimal/datapackage.json';
import minimalObservations from './fixtures/minimal/observations.json';

const BASE = 'https://example.org/thf/full/';

/** fake remote storage: url → document, with the calls recorded */
const storage = (documents: Record<string, any>) =>
    vi.fn(async (url: string) => {
        const doc = documents[url.split('?')[0]];
        if (!doc) throw new Error(`404 Not Found (${url})`);
        return structuredClone(doc);
    });

const fullPackage = () =>
    storage({
        [`${BASE}datapackage.json`]: pkg,
        [`${BASE}observations.json`]: observations,
        [`${BASE}participants.json`]: participants,
    });

describe('descriptorUrl', () => {
    it('appends datapackage.json to a folder, with or without slash', () => {
        expect(descriptorUrl(BASE)).toBe(`${BASE}datapackage.json`);
        expect(descriptorUrl('https://example.org/thf/full')).toBe(
            `${BASE}datapackage.json`
        );
    });

    it('keeps a descriptor url', () => {
        expect(descriptorUrl(`${BASE}other.json`)).toBe(`${BASE}other.json`);
    });
});

describe('localName', () => {
    it('takes the last segment of an IRI', () => {
        expect(localName('https://example.org/thf/full/observations')).toBe(
            'observations'
        );
        expect(localName('https://example.org/ns#Thing/')).toBe('Thing');
    });
});

describe('loadDataPackage', () => {
    it('lists every part of the example package as a croissant dataitem', async () => {
        const { descriptor, items } = await loadDataPackage(
            BASE,
            fullPackage()
        );

        expect(descriptor.title).toBe('Synthetic cohort and vital signs');
        expect(items.map(i => i.id)).toEqual(['participants', 'observations']);
        items.forEach(item => {
            expect(item.resourceName).toBe('dataitems');
            expect(item.kind).toBe('croissant');
        });
    });

    it('maps the part descriptor to the item', async () => {
        const { items } = await loadDataPackage(BASE, fullPackage());
        const item = items.find(i => i.id === 'observations')!;

        expect(item.name).toBe('observations');
        expect(item.metadata).toEqual({
            name: 'Synthetic systolic blood pressure observations',
            description:
                'Fabricated systolic blood pressure observations linked to fictional participants.',
            version: '1.1.0',
            labels: [
                'synthetic',
                'blood pressure',
                'LOINC',
                'access:public',
                'domain:cardiology',
                'format:text/csv',
            ],
        });
        // the descriptor, absolute: what a Croissant reader opens
        expect(item.spec.path).toBe(`${BASE}observations.json`);
        // kept whole for the detail view
        expect(item.status.descriptor.recordSet[0].field).toHaveLength(5);
    });

    it('keeps a part that can not be read, with the error', async () => {
        const fetchJson = storage({
            [`${BASE}datapackage.json`]: pkg,
            [`${BASE}participants.json`]: participants,
        });

        const { items } = await loadDataPackage(BASE, fetchJson);
        const broken = items.find(i => i.id === 'observations')!;

        expect(items).toHaveLength(2);
        expect(broken.resourceName).toBe('dataitems');
        expect(broken.metadata!.labels).toEqual([]);
        expect(broken.status.error).toMatch(/404/);
    });

    it('reads the minimal example, with only the mandatory metadata', async () => {
        const base = 'https://example.org/thf/minimal/';
        const { descriptor, items } = await loadDataPackage(
            base,
            storage({
                [`${base}datapackage.json`]: minimalPkg,
                [`${base}observations.json`]: minimalObservations,
            })
        );

        expect(descriptor.title).toBe('Minimal synthetic cohort');
        expect(items).toHaveLength(1);
        expect(items[0].metadata!.name).toBe('Synthetic observations');
        expect(items[0].metadata!.labels).toEqual([
            'access:public',
            'format:text/csv',
        ]);
    });

    it('fails when the package descriptor can not be read', async () => {
        await expect(loadDataPackage(BASE, storage({}))).rejects.toThrow(/404/);
    });
});

describe('partToItem', () => {
    it('maps a thf:Model part to a model', () => {
        const item = partToItem(
            {
                '@id': 'https://example.org/thf/full/Risk Model',
                '@type': ['sc:DataDownload', 'thf:Model'],
                contentUrl: 'models/risk.json',
            },
            `${BASE}datapackage.json`
        );

        expect(item.resourceName).toBe('models');
        // a valid entity name, whatever the IRI
        expect(item.id).toBe('risk-model');
        expect(item.spec.path).toBe(`${BASE}models/risk.json`);
    });

    it('leaves an unknown part without a resource, so it can not be imported', () => {
        const item = partToItem(
            { '@id': `${BASE}x`, '@type': ['sc:Thing'], contentUrl: 'x.json' },
            `${BASE}datapackage.json`
        );

        expect(item.resourceName).toBeUndefined();
    });
});

describe('toEntity', () => {
    it('creates the dataitem pointing to the part descriptor', async () => {
        const { items } = await loadDataPackage(BASE, fullPackage());
        const entity = toEntity(
            items.find(i => i.id === 'observations')!,
            'my-project'
        );

        expect(entity).toEqual({
            project: 'my-project',
            name: 'observations',
            kind: 'croissant',
            metadata: {
                name: 'Synthetic systolic blood pressure observations',
                description:
                    'Fabricated systolic blood pressure observations linked to fictional participants.',
                version: '1.1.0',
                labels: [
                    'synthetic',
                    'blood pressure',
                    'LOINC',
                    'access:public',
                    'domain:cardiology',
                    'format:text/csv',
                ],
            },
            spec: { path: `${BASE}observations.json` },
        });
        // the descriptor is not copied into the entity
        expect(JSON.stringify(entity)).not.toContain('recordSet');
    });
});
