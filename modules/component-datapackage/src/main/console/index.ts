// SPDX-FileCopyrightText: © 2025 DSLab - Fondazione Bruno Kessler
//
// SPDX-License-Identifier: Apache-2.0

import type { ConsoleExtensionModule } from '@digitalhub/console/features/extensions/ConsoleExtension';
import { DatapackageIcon, DatapackagePage } from './components/DatapackagePage';
import { i18n } from './i18n';

/**
 * Console extension: the data package of the project (THF, D2.3), in the
 * project menu. Its parts are browsed and imported with the external
 * explorer, as the hub.
 */
const datapackageModule: ConsoleExtensionModule = {
    components: {
        datapackagePage: DatapackagePage,
        menuIcon: DatapackageIcon,
    },
    views: {
        projects: {
            show: [
                {
                    showIn: 'menu',
                    component: 'datapackagePage',
                    label: 'Data Package',
                    icon: 'menuIcon',
                },
            ],
        },
    },
    i18n,
};

export default datapackageModule;
