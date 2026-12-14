// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { ComponentType } from 'react';
import { useTranslate } from 'react-admin';
import {
    Box,
    Chip,
    Link,
    Stack,
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableRow,
    Typography,
} from '@mui/material';
import { Section } from '@digitalhub/console/common/components/layout/Section';

/**
 * Generic view of a JSON(-LD) document: what is drawn depends on the kind of
 * each value, never on its key, so any descriptor is shown whatever blocks
 * it has (D2.3 descriptors are open: extensions add blocks).
 *
 * - text, number, boolean → text; urls and IRIs → links
 * - list of plain values → chips
 * - list of objects with the same plain keys → table
 * - object → collapsible `Section` (first level) or nested key/value list
 *
 * Labels come from `datapackage.fields.<key>` when translated, otherwise
 * from the key (`numberOfRecords` → "Number of records").
 *
 * Known blocks get a view of their own through `renderers` (by key): any
 * other block keeps the generic view.
 */

/** views of known blocks, by key: they receive the raw value */
export type JsonRenderers = Record<string, ComponentType<{ value: any }>>;

/** keys that describe the document, not its content */
const HIDDEN = new Set(['@context']);

export type Json =
    | string
    | number
    | boolean
    | null
    | Json[]
    | { [key: string]: Json };
type JsonObject = { [key: string]: Json };

const isObject = (value: Json): value is JsonObject =>
    typeof value === 'object' && value !== null && !Array.isArray(value);

const isPlain = (value: Json) => value === null || typeof value !== 'object';

const isLink = (value: string) => /^(https?:\/\/|mailto:)/.test(value);

/** `dct:license` → "License", `numberOfRecords` → "Number of records" */
export const humanize = (key: string): string => {
    const text = key
        .replace(/^@/, '')
        .replace(/^[a-z]+:/i, '')
        .replace(/([a-z0-9])([A-Z])/g, '$1 $2')
        .replace(/[_-]+/g, ' ')
        .toLowerCase();
    return text.charAt(0).toUpperCase() + text.slice(1);
};

export const useLabel = () => {
    const translate = useTranslate();
    return (key: string) =>
        translate(`datapackage.fields.${key.replace(/^@/, '')}`, {
            _: humanize(key),
        });
};

/**
 * JSON-LD aliases: `dct:license` next to `license` is the same property in
 * another vocabulary (D2.3 maps both), shown once.
 */
const isAlias = (key: string, value: JsonObject) => {
    const local = key.match(/^[a-z]+:(.+)$/i)?.[1];
    return !!local && local in value;
};

const entriesOf = (value: JsonObject) =>
    Object.entries(value).filter(
        ([key, v]) =>
            !HIDDEN.has(key) &&
            !isAlias(key, value) &&
            v !== null &&
            v !== '' &&
            !(Array.isArray(v) && v.length === 0)
    );

const MAX_COLUMNS = 8;

/** several objects with few keys overall: rows of a table */
const asRows = (list: Json[]): JsonObject[] | undefined => {
    if (list.length < 2 || !list.every(isObject)) return undefined;
    const rows = list as JsonObject[];
    const keys = new Set(rows.flatMap(row => entriesOf(row).map(([k]) => k)));
    return keys.size <= MAX_COLUMNS ? rows : undefined;
};

const PlainValue = ({ value }: { value: Json }) => {
    if (typeof value === 'boolean') {
        return <>{value ? '✓' : '✗'}</>;
    }
    const text = String(value);
    return isLink(text) ? (
        <Link
            href={text}
            target="_blank"
            rel="noopener noreferrer"
            sx={{ overflowWrap: 'anywhere' }}
        >
            {text}
        </Link>
    ) : (
        <Box component="span" sx={{ overflowWrap: 'anywhere' }}>
            {text}
        </Box>
    );
};

const Chips = ({ values }: { values: Json[] }) => (
    <Stack direction="row" sx={{ flexWrap: 'wrap', gap: 0.5 }}>
        {values.map((v, i) => {
            const text = String(v);
            return isLink(text) ? (
                <Chip
                    key={i}
                    size="small"
                    label={text}
                    component="a"
                    href={text}
                    target="_blank"
                    rel="noopener noreferrer"
                    clickable
                />
            ) : (
                <Chip key={i} size="small" label={text} />
            );
        })}
    </Stack>
);

const RowsTable = ({ rows }: { rows: JsonObject[] }) => {
    const label = useLabel();
    const columns = Array.from(
        new Set(rows.flatMap(row => entriesOf(row).map(([key]) => key)))
    );

    return (
        <Box sx={{ overflowX: 'auto' }}>
            <Table size="small">
                <TableHead>
                    <TableRow>
                        {columns.map(c => (
                            <TableCell key={c} sx={{ fontWeight: 'bold' }}>
                                {label(c)}
                            </TableCell>
                        ))}
                    </TableRow>
                </TableHead>
                <TableBody>
                    {rows.map((row, i) => (
                        <TableRow key={i}>
                            {columns.map(c => (
                                <TableCell key={c}>
                                    {row[c] != null && (
                                        <JsonValue value={row[c]} />
                                    )}
                                </TableCell>
                            ))}
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
        </Box>
    );
};

/** any value, chosen by its kind */
export const JsonValue = ({ value }: { value: Json }) => {
    if (isPlain(value)) return <PlainValue value={value} />;
    if (Array.isArray(value)) {
        if (value.every(isPlain)) return <Chips values={value} />;
        const rows = asRows(value);
        if (rows) return <RowsTable rows={rows} />;
        return (
            <Stack spacing={1}>
                {value.map((v, i) => (
                    <Box
                        key={i}
                        sx={{ borderLeft: 2, borderColor: 'divider', pl: 1.5 }}
                    >
                        <JsonValue value={v} />
                    </Box>
                ))}
            </Stack>
        );
    }
    return <Fields value={value as JsonObject} />;
};

/** key/value list of an object */
const Fields = ({ value }: { value: JsonObject }) => {
    const label = useLabel();

    return (
        <Box
            sx={{
                display: 'grid',
                gridTemplateColumns: {
                    xs: '1fr',
                    md: 'minmax(140px, 220px) 1fr',
                },
                columnGap: 2,
                rowGap: 1,
                minWidth: 0,
            }}
        >
            {entriesOf(value).map(([key, v]) => (
                <Box key={key} sx={{ display: 'contents' }}>
                    <Typography
                        variant="body2"
                        sx={{ fontWeight: 'bold', color: 'text.secondary' }}
                    >
                        {label(key)}
                    </Typography>
                    <Box sx={{ minWidth: 0 }}>
                        <JsonValue value={v} />
                    </Box>
                </Box>
            ))}
        </Box>
    );
};

/**
 * A document: plain values and lists first, then each block (object, or
 * list of objects) as a collapsible section.
 */
export const JsonLdView = ({
    value,
    omit = [],
    renderers = {},
}: {
    value: Record<string, any>;
    /** keys shown elsewhere by the caller */
    omit?: string[];
    /** views of known blocks, by key */
    renderers?: JsonRenderers;
}) => {
    const label = useLabel();
    const entries = entriesOf(value as JsonObject).filter(
        ([key]) => !omit.includes(key)
    );
    const isBlock = ([key, v]: [string, Json]) =>
        key in renderers ||
        isObject(v) ||
        (Array.isArray(v) && !v.every(isPlain));
    const simple = Object.fromEntries(entries.filter(e => !isBlock(e)));
    const blocks = entries.filter(isBlock);

    return (
        <Stack spacing={2} sx={{ minWidth: 0 }}>
            {Object.keys(simple).length > 0 && <Fields value={simple} />}
            <Box>
                {blocks.map(([key, v]) => {
                    const View = renderers[key];
                    return (
                        <Section key={key} label={label(key)}>
                            {View ? (
                                <View value={v} />
                            ) : (
                                <JsonValue value={v} />
                            )}
                        </Section>
                    );
                })}
            </Box>
        </Stack>
    );
};
