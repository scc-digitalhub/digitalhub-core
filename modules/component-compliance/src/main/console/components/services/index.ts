import type { ComplianceWidgetServices } from "../compliance-widgets/services/types";
import { createComplianceService } from "./complianceService";

export function createServices(dataProvider: any): ComplianceWidgetServices {

  return {
    complianceService: createComplianceService(dataProvider),
  };
}
