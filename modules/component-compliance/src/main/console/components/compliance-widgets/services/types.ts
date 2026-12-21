import type { ComplianceEntityKind, JsonRecord } from "../types";

/**
 * Compliance specification persistence service. Mirrors a `/compliance-spec/{kind}/{id}`
 * resource — implement this against your real backend to replace the bundled mock (see
 * services/mock/complianceService.ts).
 */
export interface ComplianceService {
  getComplianceSpec(kind: ComplianceEntityKind, entityKind: string, entityId: string): Promise<JsonRecord | null>;
  saveComplianceSpec(kind: ComplianceEntityKind, entityKind: string, entityId: string, spec: JsonRecord): Promise<JsonRecord>;
  deleteComplianceSpec(kind: ComplianceEntityKind, entityKind: string, entityId: string, extensionId?: string): Promise<void>;
}

/** Full set of services a compliance widget needs to operate. */
export interface ComplianceWidgetServices {
  complianceService: ComplianceService;
}
