import type { AccessMode, EnvironmentType, RevealPolicy } from "@/types/api";

export interface EnvironmentPolicy {
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
}

/**
 * Secure, type-aware presets mirrored by the backend defaults when access/reveal
 * fields are omitted. Collaborative types stay frictionless; everything else is
 * restricted with explicit per-member reveal.
 */
export function recommendedPolicy(type: EnvironmentType): EnvironmentPolicy {
  if (type === "DEVELOPMENT" || type === "TESTING") {
    return { accessMode: "OPEN", revealPolicy: "DEVELOPERS" };
  }
  return { accessMode: "RESTRICTED", revealPolicy: "EXPLICIT" };
}

export function policySummary(policy: EnvironmentPolicy): string {
  const access = policy.accessMode === "RESTRICTED" ? "Restricted" : "Open";
  const reveal =
    policy.revealPolicy === "EXPLICIT"
      ? "explicit"
      : policy.revealPolicy === "ADMINS"
        ? "admins"
        : "developers";
  return `${access} · ${reveal}`;
}

export function matchesRecommended(type: EnvironmentType, accessMode: AccessMode, revealPolicy: RevealPolicy): boolean {
  const recommended = recommendedPolicy(type);
  return recommended.accessMode === accessMode && recommended.revealPolicy === revealPolicy;
}

/** Returns a short warning only when a sensitive environment is less strict than recommended. */
export function policyWarning(type: EnvironmentType, accessMode: AccessMode, revealPolicy: RevealPolicy): string | null {
  if (matchesRecommended(type, accessMode, revealPolicy)) return null;
  if (type !== "PRODUCTION" && type !== "STAGING" && type !== "CUSTOM") return null;
  if (accessMode === "OPEN" && revealPolicy === "DEVELOPERS") {
    return "Open access with developer reveal is not recommended for this environment type.";
  }
  if (accessMode === "OPEN" || revealPolicy === "DEVELOPERS") {
    return "Less restrictive than the recommended policy for this environment type.";
  }
  return null;
}

export function accessModeDescription(mode: AccessMode): string {
  return mode === "RESTRICTED"
    ? "Only admins and explicitly granted members have access."
    : "All project members can read; developers and admins can write.";
}

export function revealPolicyLabel(policy: RevealPolicy): string {
  if (policy === "DEVELOPERS") return "Developers & admins";
  if (policy === "ADMINS") return "Admins only";
  return "Explicit grants only";
}

export function revealPolicyDescription(policy: RevealPolicy): string {
  if (policy === "DEVELOPERS") return "Any environment developer or admin can reveal secrets.";
  if (policy === "ADMINS") return "Only project and organization admins can reveal secrets.";
  return "Only admins and members with explicit reveal access can reveal secrets.";
}
