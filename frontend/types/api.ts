export type OrgRole = "OWNER" | "ADMIN" | "DEVELOPER" | "VIEWER";
export type ProjectRole = "ADMIN" | "DEVELOPER" | "VIEWER";
export type EnvironmentType = "DEVELOPMENT" | "STAGING" | "PRODUCTION" | "TESTING" | "CUSTOM";
export type AccessMode = "OPEN" | "RESTRICTED";
export type RevealPolicy = "DEVELOPERS" | "ADMINS" | "EXPLICIT";
export type EnvAccessLevel = "VIEWER" | "DEVELOPER";
export type EnvRole = "ADMIN" | "DEVELOPER" | "VIEWER" | "NONE";
export type ValueType = "STRING" | "NUMBER" | "BOOLEAN" | "JSON" | "URL";
export type ConfigFormat = "env" | "json" | "yaml";

export interface User {
  id: string;
  email: string;
  name: string;
  mfaEnabled: boolean;
  createdAt: string;
  lastLoginAt?: string;
}

export interface OrgMembership {
  id: string;
  name: string;
  slug: string;
  role: OrgRole;
}

export interface Me {
  user: User;
  organizations: OrgMembership[];
}

export interface OrganizationDetail {
  id: string;
  name: string;
  slug: string;
  sessionDurationHours: number;
  createdAt: string;
  updatedAt: string;
  role: OrgRole;
  canManage: boolean;
  memberCount: number;
  projectCount: number;
  environmentCount: number;
  variableCount: number;
  secretCount: number;
}

export interface OrgMember {
  userId: string;
  name: string;
  email: string;
  role: OrgRole;
  mfaEnabled: boolean;
  joinedAt: string;
}

export interface InvitationView {
  id: string;
  email: string;
  role: OrgRole;
  expiresAt: string;
  createdAt: string;
  expired: boolean;
}

export interface InvitationCreated {
  id: string;
  email: string;
  role: OrgRole;
  expiresAt: string;
  createdAt: string;
  inviteUrl: string;
}

export interface InvitationPublic {
  organizationName: string;
  organizationSlug: string;
  email: string;
  role: OrgRole;
  expiresAt: string;
}

export interface EnvironmentSummary {
  id: string;
  projectId: string;
  name: string;
  slug: string;
  type: EnvironmentType;
  description: string;
  position: number;
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
  version: number;
  variableCount: number;
  secretCount: number;
  lastSyncedAt?: string;
  updatedAt: string;
  canWrite: boolean;
  canReveal: boolean;
  canManage: boolean;
}

export interface ProjectSummary {
  id: string;
  organizationId: string;
  name: string;
  slug: string;
  description: string;
  status: "ACTIVE" | "ARCHIVED";
  environmentCount: number;
  revisionSum: number;
  variableCount: number;
  secretCount: number;
  memberCount: number;
  role: ProjectRole;
  createdAt: string;
  updatedAt: string;
  archivedAt?: string;
}

export interface ProjectPage {
  items: ProjectSummary[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
}

export interface ProjectCapabilities {
  canManageProject: boolean;
  canManageMembers: boolean;
  canCreateEnvironment: boolean;
  canDeleteProject: boolean;
  canManageAccess: boolean;
}

export interface ProjectDetail {
  id: string;
  organizationId: string;
  organizationName: string;
  name: string;
  slug: string;
  description: string;
  status: "ACTIVE" | "ARCHIVED";
  orgRole: OrgRole;
  projectRole: ProjectRole;
  capabilities: ProjectCapabilities;
  memberCount: number;
  environments: EnvironmentSummary[];
  createdAt: string;
  updatedAt: string;
  archivedAt?: string;
}

export interface ProjectMemberView {
  userId: string;
  name: string;
  email: string;
  projectRole: ProjectRole;
  orgRole: OrgRole;
  implicitAdmin: boolean;
  joinedAt: string;
}

export interface ProjectMemberCandidate {
  userId: string;
  name: string;
  email: string;
  orgRole: OrgRole;
}

export interface ProjectMembersView {
  members: ProjectMemberView[];
  candidates: ProjectMemberCandidate[];
}

export interface EnvGrantView {
  userId: string;
  name: string;
  email: string;
  accessLevel: EnvAccessLevel;
  canRevealSecrets: boolean;
  projectRole: ProjectRole;
}

export interface EnvironmentDetail {
  id: string;
  projectId: string;
  projectName: string;
  organizationId: string;
  name: string;
  slug: string;
  type: EnvironmentType;
  description: string;
  position: number;
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
  version: number;
  variableCount: number;
  secretCount: number;
  lastSyncedAt?: string;
  createdAt: string;
  updatedAt: string;
  orgRole: OrgRole;
  projectRole: ProjectRole;
  effectiveRole: EnvRole;
  canWrite: boolean;
  canReveal: boolean;
  canManage: boolean;
  archived: boolean;
  explicitGrant?: EnvGrantView;
}

export interface ProjectMemberEnvAccess {
  userId: string;
  name: string;
  email: string;
  orgRole: OrgRole;
  projectRole: ProjectRole;
  implicitAdmin: boolean;
  effectiveRole: EnvRole;
  effectiveCanReveal: boolean;
  explicitGrant?: EnvGrantView;
}

export interface EnvironmentAccessView {
  environmentId: string;
  environmentName: string;
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
  canManage: boolean;
  members: ProjectMemberEnvAccess[];
}

export interface CompareEnvironmentRef {
  id: string;
  name: string;
  slug: string;
  version: number;
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
  canWrite: boolean;
  canReveal: boolean;
}

export interface CompareEntry {
  key: string;
  status: "SAME" | "CHANGED" | "ONLY_BASE" | "ONLY_TARGET";
  changed: boolean;
  baseValue?: string;
  targetValue?: string;
  baseMasked: boolean;
  targetMasked: boolean;
  baseIsSecret: boolean;
  targetIsSecret: boolean;
  baseValueType?: ValueType;
  targetValueType?: ValueType;
}

export interface CompareView {
  base: CompareEnvironmentRef;
  target: CompareEnvironmentRef;
  summary: {
    total: number;
    same: number;
    changed: number;
    onlyBase: number;
    onlyTarget: number;
    missing: number;
  };
  entries: CompareEntry[];
}

export interface AccessibleProjectAccess {
  projectId: string;
  projectName: string;
  projectSlug: string;
  projectStatus: string;
  environments: Array<{
    id: string;
    name: string;
    slug: string;
    accessMode: AccessMode;
    revealPolicy: RevealPolicy;
    version: number;
    grants: EnvGrantView[];
  }>;
}

export interface AccessOverview {
  projects: AccessibleProjectAccess[];
  policy: Record<string, unknown>;
}

export interface VariableView {
  id: string;
  environmentId: string;
  key: string;
  valueType: ValueType;
  isSecret: boolean;
  value?: string;
  masked: boolean;
  description: string;
  tags: string[];
  expiresAt?: string;
  rotatedAt?: string;
  createdAt: string;
  updatedAt: string;
  updatedBy?: { id: string; name: string };
}

export interface VariablePage {
  items: VariableView[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
}

export interface VersionSummary {
  id: string;
  version: number;
  message: string;
  summary: { added?: number; updated?: number; deleted?: number; rotated?: number };
  variableCount: number;
  createdBy?: { id: string; name: string };
  createdAt: string;
}

export interface VersionPage {
  items: VersionSummary[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
}

export interface VersionChange {
  key: string;
  operation: "CREATED" | "UPDATED" | "DELETED";
  changedFields: string[];
  oldValue?: string;
  newValue?: string;
  oldMasked: boolean;
  newMasked: boolean;
  oldIsSecret: boolean;
  newIsSecret: boolean;
  secretRotated: boolean;
}

export interface VersionCompareRef {
  version: number;
  message: string;
  variableCount: number;
  createdAt: string;
}

export interface VersionCompareEntry {
  key: string;
  status: "SAME" | "CHANGED" | "ADDED" | "REMOVED";
  changed: boolean;
  oldValue?: string;
  newValue?: string;
  oldMasked: boolean;
  newMasked: boolean;
  oldIsSecret: boolean;
  newIsSecret: boolean;
  oldValueType?: ValueType;
  newValueType?: ValueType;
}

export interface VersionCompareSummary {
  total: number;
  same: number;
  changed: number;
  added: number;
  removed: number;
}

export interface VersionCompareView {
  from: VersionCompareRef;
  to: VersionCompareRef;
  summary: VersionCompareSummary;
  entries: VersionCompareEntry[];
}

export interface VersionDetail {
  version: number;
  message: string;
  summary: { added?: number; updated?: number; deleted?: number; rotated?: number };
  variableCount: number;
  createdBy?: { id: string; name: string };
  createdAt: string;
  changes: VersionChange[];
}

export interface VariableHistoryItem {
  id: string;
  version: number;
  operation: "CREATED" | "UPDATED" | "DELETED";
  changedFields: string[];
  oldValue?: string;
  newValue?: string;
  oldMasked: boolean;
  newMasked: boolean;
  secretRotated: boolean;
  message: string;
  actor?: { id: string; name: string };
  createdAt: string;
}

export interface ImportResult {
  version: number;
  added: number;
  updated: number;
  deleted: number;
  unchanged: number;
  total: number;
  message: string;
}

export interface CopyResult {
  sourceEnvironmentId: string;
  targetEnvironmentId: string;
  version: number;
  added: number;
  updated: number;
  deleted: number;
  unchanged: number;
  message: string;
}

export interface RollbackResult {
  version: number;
  rolledBackTo: number;
  added: number;
  updated: number;
  deleted: number;
  unchanged: number;
}

export interface AuditLog {
  id: string;
  action: string;
  actorName?: string;
  actorEmail?: string;
  actorUserId?: string;
  projectId?: string;
  environmentId?: string;
  resourceType: string;
  resourceId?: string;
  metadata?: Record<string, unknown>;
  ipAddress?: string;
  createdAt: string;
}

export interface AuditPage {
  items: AuditLog[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
}

export interface DashboardResponse {
  organizationId: string;
  organizationName: string;
  counts: { projects: number; environments: number; members: number; variables: number; secrets: number };
  activitySeries: Array<{ date: string; changes: number; secretAccess: number }>;
  recentActivity: AuditLog[];
  secretActivity: AuditLog[];
  syncStatus: Array<{
    environmentId: string;
    projectId: string;
    environmentName: string;
    projectName: string;
    version: number;
    variableCount: number;
    secretCount: number;
    accessMode: AccessMode;
    revealPolicy: RevealPolicy;
    updatedAt: string;
    lastSyncedAt?: string;
  }>;
  projectNames: Record<string, string>;
  environmentNames: Record<string, string>;
}

export interface NotificationView {
  id: string;
  type: string;
  title: string;
  body: string;
  link?: string;
  projectId?: string;
  environmentId?: string;
  read: boolean;
  readAt?: string;
  createdAt: string;
}

export interface NotificationPage {
  items: NotificationView[];
  total: number;
  page: number;
  size: number;
  totalPages: number;
  unreadCount: number;
}

export interface SessionView {
  id: string;
  ipAddress?: string;
  userAgent?: string;
  createdAt: string;
  lastUsedAt: string;
  expiresAt: string;
  current: boolean;
}

export interface TokenView {
  id: string;
  name: string;
  tokenPrefix: string;
  tokenType: "CLI" | "SERVICE";
  scopes: string[];
  organizationId?: string;
  projectId?: string;
  projectName?: string;
  environmentId?: string;
  environmentName?: string;
  expiresAt: string;
  revokedAt?: string;
  lastUsedAt?: string;
  createdAt: string;
  active: boolean;
}

export interface TokenCreated {
  token: TokenView;
  apiToken: string;
}

export interface DekView {
  id: string;
  kekKeyId: string;
  status: "ACTIVE" | "RETIRED";
  createdAt: string;
  retiredAt?: string;
}

export interface VaultConnectionView {
  address: string;
  keyName: string;
  transitMount: string;
  namespace?: string | null;
  tokenConfigured: boolean;
  caConfigured: boolean;
}

export interface SecurityOverview {
  organizationId: string;
  keyProvider: string;
  activeMasterKeyId: string | null;
  availableMasterKeyIds: string[];
  activeDek?: DekView;
  deks: DekView[];
  liveSecrets: number;
  snapshotSecrets: number;
  webhooks: number;
  sessionDurationHours: number;
  keyProviderMode: string;
  keyProviderSource: string;
  vaultEditable: boolean;
  vaultConnection?: VaultConnectionView | null;
  keyProviderError?: string | null;
}

export interface DekRotationResult {
  organizationId: string;
  previousDekId?: string;
  newDekId: string;
  activeMasterKeyId: string;
  liveSecretsReEncrypted: number;
  snapshotSecretsReEncrypted: number;
  webhookSecretsReEncrypted: number;
}

export interface KekRewrapResult {
  organizationId: string;
  activeMasterKeyId: string;
  deksChecked: number;
  deksRewrapped: number;
  deksAlreadyUnderActiveKey: number;
  mfaSecretsRewrapped: number;
}

export interface WebhookView {
  id: string;
  organizationId: string;
  name: string;
  url: string;
  events: string[];
  enabled: boolean;
  createdAt: string;
  updatedAt: string;
  lastDeliveryAt?: string;
  lastDeliveryStatus?: "SUCCESS" | "FAILED" | "PENDING";
}

export interface WebhookList {
  items: WebhookView[];
  availableEvents: string[];
}

export interface WebhookDelivery {
  id: string;
  webhookId: string;
  event: string;
  status: "PENDING" | "SUCCESS" | "FAILED";
  responseStatus?: number;
  errorMessage?: string;
  attempts: number;
  createdAt: string;
  deliveredAt?: string;
}
