import * as React from "react";
import { Boxes, Code2, FlaskConical, Globe, Lock, Rocket, Unlock } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { cn, titleCase } from "@/lib/utils";
import type { AccessMode, EnvironmentType, OrgRole, ProjectRole, RevealPolicy, ValueType } from "@/types/api";

export function EnvironmentTypeIcon({ type, className }: { type: EnvironmentType; className?: string }) {
  const Icon = type === "DEVELOPMENT" ? Code2 : type === "STAGING" ? FlaskConical : type === "PRODUCTION" ? Rocket : type === "TESTING" ? FlaskConical : Boxes;
  return <Icon className={cn("h-4 w-4", className)} aria-hidden />;
}

export function EnvironmentTypeBadge({ type }: { type: EnvironmentType }) {
  const tone = type === "PRODUCTION" ? "orange" : type === "STAGING" ? "blue" : type === "DEVELOPMENT" ? "success" : "neutral";
  return (
    <Badge variant={tone}>
      <EnvironmentTypeIcon type={type} />
      {titleCase(type)}
    </Badge>
  );
}

export function AccessModeBadge({ mode }: { mode: AccessMode }) {
  return mode === "RESTRICTED" ? (
    <Badge variant="warning"><Lock /> Restricted</Badge>
  ) : (
    <Badge variant="neutral"><Unlock /> Open</Badge>
  );
}

export function RevealPolicyBadge({ policy }: { policy: RevealPolicy }) {
  const label = policy === "DEVELOPERS" ? "Dev reveal" : policy === "ADMINS" ? "Admin reveal" : "Explicit reveal";
  const variant = policy === "DEVELOPERS" ? "blue" : policy === "ADMINS" ? "orange" : "warning";
  return <Badge variant={variant}>{label}</Badge>;
}

export function OrgRoleBadge({ role }: { role: OrgRole }) {
  const variant = role === "OWNER" ? "orange" : role === "ADMIN" ? "blue" : role === "DEVELOPER" ? "secondary" : "outline";
  return <Badge variant={variant}>{titleCase(role)}</Badge>;
}

export function ProjectRoleBadge({ role }: { role: ProjectRole }) {
  const variant = role === "ADMIN" ? "orange" : role === "DEVELOPER" ? "blue" : "outline";
  return <Badge variant={variant}>{role === "ADMIN" ? "Project admin" : titleCase(role)}</Badge>;
}

export function ValueTypeBadge({ type }: { type: ValueType }) {
  return <Badge variant="outline" className="font-mono text-[10px] uppercase tracking-wide">{type}</Badge>;
}

export function StatusDot({ tone = "neutral" }: { tone?: "success" | "warning" | "danger" | "neutral" | "orange" }) {
  const colors = {
    success: "bg-emerald-500",
    warning: "bg-amber-500",
    danger: "bg-red-500",
    neutral: "bg-muted-foreground/50",
    orange: "bg-primary",
  };
  return <span aria-hidden className={cn("inline-block h-1.5 w-1.5 rounded-full", colors[tone])} />;
}

export function ScopeBadge({ scope }: { scope: string }) {
  return (
    <Badge variant={scope === "sync:write" ? "orange" : "blue"} className="font-mono text-[10px]">
      <Globe /> {scope}
    </Badge>
  );
}
