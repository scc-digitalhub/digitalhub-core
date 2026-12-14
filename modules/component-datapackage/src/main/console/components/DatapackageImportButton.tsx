// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import { useState } from 'react';
import { Button, ButtonProps, Confirm, useTranslate } from 'react-admin';
import FlashOnIcon from '@mui/icons-material/FlashOn';
import {
    ExternalItem,
    displayName,
} from '@digitalhub/console/features/external';
import { useDatapackageImport } from '../useDatapackage';

/** Imports the part into the project, after a confirmation. */
export const DatapackageImportButton = ({
    item,
    ...props
}: ButtonProps & { item: ExternalItem }) => {
    const translate = useTranslate();
    const [open, setOpen] = useState(false);
    const { importItem, isPending } = useDatapackageImport();

    return (
        <>
            <Button
                size="small"
                label="actions.import"
                onClick={() => setOpen(true)}
                // a part that can not be read has nothing to point to
                disabled={
                    !item.resourceName || !!item.status?.error || isPending
                }
                {...props}
            >
                <FlashOnIcon fontSize="small" />
            </Button>
            <Confirm
                isOpen={open}
                title={translate('pages.datapackage.add_direct_confirm_title')}
                content={translate(
                    'pages.datapackage.add_direct_confirm_content',
                    { name: displayName(item) }
                )}
                onConfirm={() => {
                    setOpen(false);
                    importItem(item);
                }}
                onClose={() => setOpen(false)}
            />
        </>
    );
};
