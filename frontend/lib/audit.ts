import type { AuditLog } from "@/types/api";
import { titleCase } from "@/lib/utils";

export interface AuditMeta {
  label: string;
  tone: "neutral" | "orange" | "green" | "red" | "amber" | "blue";
}

const ACTION_META: Record<string, AuditMeta> = {
  SECRET_REVEALED: { label: "Secret revealed", tone: "amber" },
  SECRETS_EXPORTED: { label: "Secrets exported", tone: "amber" },
  SECRET_ROTATED: { label: "Secret rotated", tone: "orange" },
  CONFIG_EXPORTED: { label: "Config exported", tone: "neutral" },
  SYNC_PULL: { label: "CLI pull", tone: "blue" },
  SYNC_PUSH: { label: "CLI push", tone: "blue" },
  VARIABLE_CREATED: { label: "Variable added", tone: "green" },
  VARIABLE_UPDATED: { label: "Variable updated", tone: "orange" },
  VARIABLE_DELETED: { label: "Variable deleted", tone: "red" },
  VARIABLES_IMPORTED: { label: "Variables imported", tone: "orange" },
  VARIABLES_COPIED: { label: "Variables copied", tone: "orange" },
  VERSION_ROLLED_BACK: { label: "Version rolled back", tone: "amber" },
  ENVIRONMENT_CREATED: { label: "Environment created", tone: "green" },
  ENVIRONMENT_UPDATED: { label: "Environment updated", tone: "orange" },
  ENVIRONMENT_DELETED: { label: "Environment deleted", tone: "red" },
  ENV_ACCESS_GRANTED: { label: "Env access granted", tone: "orange" },
  ENV_ACCESS_UPDATED: { label: "Env access updated", tone: "orange" },
  ENV_ACCESS_REVOKED: { label: "Env access revoked", tone: "red" },
  PROJECT_CREATED: { label: "Project created", tone: "green" },
  PROJECT_UPDATED: { label: "Project updated", tone: "neutral" },
  PROJECT_ARCHIVED: { label: "Project archived", tone: "amber" },
  PROJECT_RESTORED: { label: "Project restored", tone: "green" },
  PROJECT_DELETED: { label: "Project deleted", tone: "red" },
  PROJECT_MEMBER_ADDED: { label: "Project member added", tone: "green" },
  PROJECT_MEMBER_UPDATED: { label: "Project role changed", tone: "orange" },
  PROJECT_MEMBER_REMOVED: { label: "Project member removed", tone: "red" },
  ORGANIZATION_CREATED: { label: "Organization created", tone: "green" },
  ORGANIZATION_UPDATED: { label: "Organization updated", tone: "neutral" },
  INVITATION_CREATED: { label: "Invitation created", tone: "neutral" },
  INVITATION_CANCELLED: { label: "Invitation cancelled", tone: "neutral" },
  INVITATION_ACCEPTED: { label: "Invitation accepted", tone: "green" },
  MEMBER_ROLE_CHANGED: { label: "Member role changed", tone: "orange" },
  MEMBER_REMOVED: { label: "Member removed", tone: "red" },
  TOKEN_CREATED: { label: "API token created", tone: "neutral" },
  TOKEN_REVOKED: { label: "API token revoked", tone: "red" },
  WEBHOOK_CREATED: { label: "Webhook created", tone: "green" },
  WEBHOOK_UPDATED: { label: "Webhook updated", tone: "neutral" },
  WEBHOOK_DELETED: { label: "Webhook deleted", tone: "red" },
  WEBHOOK_TESTED: { label: "Webhook tested", tone: "neutral" },
  DEK_ROTATED: { label: "Encryption key rotated", tone: "orange" },
  KEK_REWRAPPED: { label: "Master key re-wrapped DEKs", tone: "orange" },
  LOGIN_SUCCESS: { label: "Signed in", tone: "green" },
  LOGIN_FAILED: { label: "Sign-in failed", tone: "red" },
  LOGOUT: { label: "Signed out", tone: "neutral" },
  CLI_LOGIN: { label: "CLI signed in", tone: "blue" },
  CLI_LOGIN_FAILED: { label: "CLI sign-in failed", tone: "red" },
  CLI_LOGOUT: { label: "CLI signed out", tone: "neutral" },
  REGISTERED: { label: "Account registered", tone: "green" },
  PASSWORD_CHANGED: { label: "Password changed", tone: "orange" },
  PASSWORD_RESET_REQUESTED: { label: "Password reset requested", tone: "neutral" },
  PASSWORD_RESET_COMPLETED: { label: "Password reset completed", tone: "orange" },
  MFA_ENABLED: { label: "MFA enabled", tone: "green" },
  MFA_DISABLED: { label: "MFA disabled", tone: "amber" },
  SESSION_REVOKED: { label: "Session revoked", tone: "neutral" },
  SESSION_REVOKED_OTHERS: { label: "Other sessions revoked", tone: "neutral" },
  PROFILE_UPDATED: { label: "Profile updated", tone: "neutral" },
};

export const AUDIT_ACTIONS = Object.keys(ACTION_META);

export function auditMeta(action: string): AuditMeta {
  return ACTION_META[action] ?? { label: titleCase(action), tone: "neutral" };
}

function text(metadata: Record<string, unknown> | undefined, key: string): string | undefined {
  const value = metadata?.[key];
  if (typeof value === "string" && value.length > 0) return value;
  if (typeof value === "number" || typeof value === "boolean") return String(value);
  return undefined;
}

/** Human readable, non-sensitive summary derived solely from audit metadata and names. */
export function describeAudit(log: AuditLog, projectNames?: Record<string, string>, environmentNames?: Record<string, string>): string {
  const m = log.metadata ?? {};
  const key = text(m, "key");
  const project = log.projectId ? projectNames?.[log.projectId] : undefined;
  const env = log.environmentId ? environmentNames?.[log.environmentId] : undefined;
  const name = text(m, "name");
  const email = text(m, "email");
  switch (log.action) {
    case "SECRET_REVEALED":
      return key ? `Revealed ${key}${env ? ` in ${env}` : ""}` : "Revealed a secret value";
    case "SECRET_ROTATED":
      return key ? `Rotated ${key}${env ? ` in ${env}` : ""}` : "Rotated a secret";
    case "VARIABLE_CREATED":
    case "VARIABLE_UPDATED":
    case "VARIABLE_DELETED":
      return key ? `${key}${env ? ` in ${env}` : ""}` : (project ?? "Variable changed");
    case "SYNC_PULL": {
      const version = text(m, "version");
      const vars = text(m, "variableCount");
      return `${env ?? "Environment"}${version ? ` v${version}` : ""}${vars ? ` · ${vars} variables` : ""}`;
    }
    case "SYNC_PUSH": {
      const added = text(m, "added") ?? "0";
      const updated = text(m, "updated") ?? "0";
      const deleted = text(m, "deleted") ?? "0";
      return `${env ?? "Environment"} · +${added} ~${updated} -${deleted}`;
    }
    case "CONFIG_EXPORTED": {
      const format = text(m, "format");
      const included = m["includeSecrets"] === true;
      return `${env ?? "Environment"} as ${format ?? "file"}${included ? " (with secrets)" : ""}`;
    }
    case "VARIABLES_IMPORTED": {
      const added = text(m, "added") ?? "0";
      const updated = text(m, "updated") ?? "0";
      const deleted = text(m, "deleted") ?? "0";
      return `${env ?? "Environment"} from ${text(m, "format") ?? "file"} · +${added} ~${updated} -${deleted}`;
    }
    case "VARIABLES_COPIED":
      return `${text(m, "sourceEnvironmentName") ?? "another environment"} → ${env ?? "environment"}`;
    case "VERSION_ROLLED_BACK":
      return `${env ?? "Environment"} restored to v${text(m, "rolledBackTo") ?? "?"}`;
    case "ENVIRONMENT_CREATED":
    case "ENVIRONMENT_UPDATED":
    case "ENVIRONMENT_DELETED":
      return `${name ?? env ?? "Environment"}${project ? ` in ${project}` : ""}`;
    case "ENV_ACCESS_GRANTED":
    case "ENV_ACCESS_UPDATED":
    case "ENV_ACCESS_REVOKED": {
      const who = email ?? "member";
      const level = text(m, "accessLevel");
      return `${who}${env ? ` on ${env}` : ""}${level ? ` · ${titleCase(level)}` : ""}`;
    }
    case "PROJECT_CREATED":
    case "PROJECT_UPDATED":
    case "PROJECT_ARCHIVED":
    case "PROJECT_RESTORED":
    case "PROJECT_DELETED":
      return name ?? project ?? "Project";
    case "PROJECT_MEMBER_ADDED":
    case "PROJECT_MEMBER_UPDATED":
    case "PROJECT_MEMBER_REMOVED":
      return `${email ?? "Member"}${text(m, "role") ? ` · ${titleCase(text(m, "role") ?? "")}` : ""}`;
    case "MEMBER_ROLE_CHANGED":
      return `${text(m, "oldRole") ?? "?"} → ${text(m, "newRole") ?? "?"}`;
    case "INVITATION_CREATED":
    case "INVITATION_CANCELLED":
    case "INVITATION_ACCEPTED":
      return `${email ?? "Invitation"}${text(m, "role") ? ` · ${titleCase(text(m, "role") ?? "")}` : ""}`;
    case "TOKEN_CREATED":
    case "TOKEN_REVOKED":
      return name ? `${name}${text(m, "tokenPrefix") ? ` (${text(m, "tokenPrefix")}…)` : ""}` : "API token";
    case "DEK_ROTATED": {
      const live = text(m, "liveSecretsReEncrypted") ?? "0";
      const snaps = text(m, "snapshotSecretsReEncrypted") ?? "0";
      return `Re-encrypted ${live} live and ${snaps} snapshot secrets`;
    }
    case "KEK_REWRAPPED":
      return `${text(m, "deksRewrapped") ?? "0"} of ${text(m, "deksChecked") ?? "0"} DEKs re-wrapped`;
    case "CLI_LOGIN":
    case "CLI_LOGOUT":
      return name ?? "CLI token";
    case "LOGIN_FAILED":
    case "CLI_LOGIN_FAILED":
      return text(m, "reason") ? `Reason: ${text(m, "reason")}` : "Invalid credentials";
    default:
      return name ?? project ?? env ?? (log.resourceType ? titleCase(log.resourceType) : "Activity");
  }
}
