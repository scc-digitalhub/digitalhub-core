// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { useTranslate } from 'react-admin';
import { Box, Button, Chip, Stack, Typography } from '@mui/material';
import DownloadIcon from '@mui/icons-material/Download';
import InsertDriveFileOutlinedIcon from '@mui/icons-material/InsertDriveFileOutlined';
import FolderOutlinedIcon from '@mui/icons-material/FolderOutlined';
import { IdField } from '@digitalhub/console/common/components/fields/IdField';

const asList = <T,>(value: T | T[] | undefined | null): T[] =>
    value == null ? [] : ([] as T[]).concat(value);

/** 132 → "132 B", 2048 → "2 KB" */
export const formatBytes = (bytes: number): string => {
    const units = ['B', 'KB', 'MB', 'GB', 'TB'];
    let n = bytes;
    let u = 0;
    while (n >= 1024 && u < units.length - 1) {
        n /= 1024;
        u++;
    }
    return `${u === 0 ? n : n.toFixed(1).replace(/\.0$/, '')} ${units[u]}`;
};

const isFileSet = (file: Record<string, any>) =>
    asList<string>(file['@type']).some(t => /FileSet$/.test(t));

/** the checksum: `sha256`, or `checksum: {algorithm, value}` (DCAT) */
const checksumOf = (file: Record<string, any>) =>
    file.sha256
        ? { algorithm: 'sha256', value: String(file.sha256) }
        : file.md5
          ? { algorithm: 'md5', value: String(file.md5) }
          : file.checksum?.value
            ? {
                  algorithm: String(file.checksum.algorithm ?? 'checksum'),
                  value: String(file.checksum.value),
              }
            : undefined;

const FileRow = ({ file }: { file: Record<string, any> }) => {
    const translate = useTranslate();
    const url = typeof file.contentUrl === 'string' ? file.contentUrl : null;
    const formats = Array.from(
        new Set(asList<string>(file.encodingFormat ?? file.mediaType))
    );
    const checksum = checksumOf(file);
    const Icon = isFileSet(file)
        ? FolderOutlinedIcon
        : InsertDriveFileOutlinedIcon;

    return (
        <Stack
            direction="row"
            spacing={2}
            sx={{
                alignItems: 'flex-start',
                border: 1,
                borderColor: 'divider',
                borderRadius: 1,
                p: 1.5,
            }}
        >
            <Icon color="action" sx={{ mt: 0.25 }} />
            <Box sx={{ flex: 1, minWidth: 0 }}>
                <Typography
                    sx={{ fontWeight: 'bold', overflowWrap: 'anywhere' }}
                >
                    {file.name ?? url ?? file['@id']}
                </Typography>
                {file.description && (
                    <Typography variant="body2" color="text.secondary">
                        {file.description}
                    </Typography>
                )}
                <Stack
                    direction="row"
                    sx={{
                        flexWrap: 'wrap',
                        gap: 1,
                        alignItems: 'center',
                        mt: 1,
                    }}
                >
                    {formats.map(f => (
                        <Chip key={f} size="small" label={f} />
                    ))}
                    {typeof file.byteSize === 'number' && (
                        <Chip
                            size="small"
                            variant="outlined"
                            label={formatBytes(file.byteSize)}
                        />
                    )}
                    {asList<string>(file.includes).map(pattern => (
                        <Chip
                            key={pattern}
                            size="small"
                            variant="outlined"
                            label={pattern}
                            sx={{ fontFamily: 'monospace' }}
                        />
                    ))}
                    {checksum && (
                        <Stack
                            direction="row"
                            spacing={0.5}
                            sx={{ alignItems: 'center' }}
                        >
                            <Typography
                                variant="caption"
                                color="text.secondary"
                            >
                                {checksum.algorithm}
                            </Typography>
                            <IdField
                                source="checksum"
                                label={checksum.algorithm}
                                value={checksum.value}
                                truncate={12}
                                variant="monospaced"
                            />
                        </Stack>
                    )}
                </Stack>
            </Box>
            {url && !isFileSet(file) && (
                <Button
                    size="small"
                    variant="outlined"
                    startIcon={<DownloadIcon />}
                    href={url}
                    target="_blank"
                    rel="noopener noreferrer"
                    sx={{ flexShrink: 0 }}
                >
                    {translate('datapackage.files.download')}
                </Button>
            )}
        </Stack>
    );
};

/**
 * Files of a part (Croissant `FileObject` / `FileSet`): format, size,
 * checksum and download.
 */
export const DistributionView = ({ value }: { value: any }) => (
    <Stack spacing={1}>
        {asList<Record<string, any>>(value).map((file, i) => (
            <FileRow key={file['@id'] ?? i} file={file} />
        ))}
    </Stack>
);
