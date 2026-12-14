// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { ReactNode } from 'react';
import { useTranslate } from 'react-admin';
import {
    Box,
    Chip,
    ChipProps,
    Link,
    Stack,
    Table,
    TableBody,
    TableCell,
    TableHead,
    TableRow,
    Tooltip,
    Typography,
} from '@mui/material';
import KeyIcon from '@mui/icons-material/Key';
import { localName } from '../dataPackage';

const asList = <T,>(value: T | T[] | undefined | null): T[] =>
    value == null ? [] : ([] as T[]).concat(value);

/** `sc:Integer`, `https://schema.org/Integer` → "Integer" */
const typeName = (type: string) => localName(type).replace(/^[a-z]+:/i, '');

/** ids of the key fields: `key` is one reference or a list */
const keyIds = (recordSet: Record<string, any>) =>
    new Set(
        asList<any>(recordSet.key).map(k =>
            typeof k === 'string' ? k : k?.['@id']
        )
    );

const PRIVACY_COLORS: Record<string, ChipProps['color']> = {
    'non-sensitive': 'success',
    'quasi-identifier': 'warning',
    identifier: 'error',
    sensitive: 'error',
};

const privacyColor = (value: string): ChipProps['color'] =>
    PRIVACY_COLORS[value] ?? 'default';

type Column = {
    key: string;
    label: string;
    cell: (field: Record<string, any>) => ReactNode;
};

const FieldsTable = ({ recordSet }: { recordSet: Record<string, any> }) => {
    const translate = useTranslate();
    const fields = asList<Record<string, any>>(recordSet.field);
    const keys = keyIds(recordSet);

    // a column only when some field has the value
    const columns: Column[] = (
        [
            {
                key: 'name',
                label: translate('datapackage.schema.column'),
                cell: f => (
                    <Stack
                        direction="row"
                        spacing={0.5}
                        sx={{ alignItems: 'center' }}
                    >
                        <Box
                            component="span"
                            sx={{ fontFamily: 'monospace', fontWeight: 'bold' }}
                        >
                            {f.name ?? localName(f['@id'] ?? '')}
                        </Box>
                        {keys.has(f['@id']) && (
                            <Tooltip
                                title={translate('datapackage.schema.key')}
                            >
                                <KeyIcon fontSize="inherit" color="primary" />
                            </Tooltip>
                        )}
                    </Stack>
                ),
            },
            {
                key: 'dataType',
                label: translate('datapackage.schema.type'),
                cell: f => asList<string>(f.dataType).map(typeName).join(', '),
            },
            {
                key: 'privacyClass',
                label: translate('datapackage.schema.privacy'),
                cell: f =>
                    f.privacyClass && (
                        <Chip
                            size="small"
                            variant="outlined"
                            label={f.privacyClass}
                            color={privacyColor(f.privacyClass)}
                        />
                    ),
            },
            {
                key: 'semantic',
                label: translate('datapackage.schema.semantic'),
                cell: f =>
                    asList<string>(f.semantic).map(iri => (
                        <Link
                            key={iri}
                            href={iri}
                            target="_blank"
                            rel="noopener noreferrer"
                            sx={{ display: 'block' }}
                        >
                            {localName(iri)}
                        </Link>
                    )),
            },
            {
                key: 'description',
                label: translate('datapackage.schema.description'),
                cell: f => f.description,
            },
        ] as Column[]
    ).filter(c => c.key === 'name' || fields.some(f => f[c.key] != null));

    return (
        <Box sx={{ overflowX: 'auto' }}>
            <Table size="small">
                <TableHead>
                    <TableRow>
                        {columns.map(c => (
                            <TableCell key={c.key} sx={{ fontWeight: 'bold' }}>
                                {c.label}
                            </TableCell>
                        ))}
                    </TableRow>
                </TableHead>
                <TableBody>
                    {fields.map((f, i) => (
                        <TableRow key={f['@id'] ?? i}>
                            {columns.map(c => (
                                <TableCell key={c.key}>{c.cell(f)}</TableCell>
                            ))}
                        </TableRow>
                    ))}
                </TableBody>
            </Table>
        </Box>
    );
};

/**
 * Croissant record sets: the columns of each table, with type, privacy
 * class and semantic code. The source of each field (file and column) is
 * left out: it repeats the distribution.
 */
export const RecordSetView = ({ value }: { value: any }) => {
    const translate = useTranslate();
    const recordSets = asList<Record<string, any>>(value);

    return (
        <Stack spacing={3}>
            {recordSets.map((rs, i) => {
                const count = asList(rs.field).length;
                return (
                    <Box key={rs['@id'] ?? i}>
                        <Typography sx={{ fontWeight: 'bold' }}>
                            {rs.name ?? localName(rs['@id'] ?? '')}
                            <Typography
                                component="span"
                                variant="body2"
                                color="text.secondary"
                                sx={{ ml: 1 }}
                            >
                                {translate('datapackage.fields_count', {
                                    smart_count: count,
                                })}
                            </Typography>
                        </Typography>
                        {rs.description && (
                            <Typography
                                variant="body2"
                                color="text.secondary"
                                sx={{ mb: 1 }}
                            >
                                {rs.description}
                            </Typography>
                        )}
                        <FieldsTable recordSet={rs} />
                    </Box>
                );
            })}
        </Stack>
    );
};
