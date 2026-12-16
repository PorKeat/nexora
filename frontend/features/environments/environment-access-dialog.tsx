"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Check, Eye, Lock, Save, ShieldCheck, Trash2, TriangleAlert } from "lucide-react";
import { toast } from "sonner";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import { Avatar } from "@/components/ui/avatar";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { OrgRoleBadge, ProjectRoleBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { titleCase } from "@/lib/utils";
import type { AccessMode, EnvAccessLevel, EnvironmentAccessView, EnvironmentDetail, ProjectMemberEnvAccess, RevealPolicy } from "@/types/api";
import {
  accessModeDescription,
  policySummary,
  policyWarning,
  recommendedPolicy,
  revealPolicyDescription,
  revealPolicyLabel,
} from "@/features/environments/policy-presets";

function AccessMemberRow({
  member,
  envId,
  accessMode,
  revealPolicy,
}: {
  member: ProjectMemberEnvAccess;
  envId: string;
  accessMode: AccessMode;
  revealPolicy: RevealPolicy;
}) {
  const queryClient = useQueryClient();
  const eligible = !member.implicitAdmin && member.projectRole !== "ADMIN";
  const [level, setLevel] = React.useState<EnvAccessLevel>(member.explicitGrant?.accessLevel ?? "VIEWER");
  const [canReveal, setCanReveal] = React.useState<boolean>(member.explicitGrant?.canRevealSecrets ?? false);
  const [touched, setTouched] = React.useState(false);
  const [busy, setBusy] = React.useState(false);

  React.useEffect(() => {
    setLevel(member.explicitGrant?.accessLevel ?? "VIEWER");
    setCanReveal(member.explicitGrant?.canRevealSecrets ?? false);
    setTouched(false);
  }, [member.explicitGrant]);

  const viewerProjectRole = member.projectRole === "VIEWER";
  const revealAllowed = revealPolicy === "EXPLICIT" && !viewerProjectRole;
  const desiredReveal = revealAllowed && canReveal;
  const differsFromGrant = member.explicitGrant
    ? level !== member.explicitGrant.accessLevel || desiredReveal !== member.explicitGrant.canRevealSecrets
    : true;
  const needsGrant = !member.explicitGrant
    && (accessMode === "RESTRICTED" || (revealPolicy === "EXPLICIT" && !viewerProjectRole));
  const canSave = eligible && !busy && (viewerProjectRole
    ? accessMode === "RESTRICTED" && !member.explicitGrant
    : touched || (!!member.explicitGrant && differsFromGrant) || needsGrant);

  async function save() {
    setBusy(true);
    try {
      await apiFetch<EnvironmentAccessView>(`/environments/${envId}/access/${member.userId}`, {
        method: "PUT",
        body: { accessLevel: level, canRevealSecrets: desiredReveal },
      });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["env-access", envId] }),
        queryClient.invalidateQueries({ queryKey: ["environment", envId] }),
        queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["project-activity"] }),
      ]);
      toast.success(`Access updated for ${member.name}`);
      setTouched(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function removeGrant() {
    setBusy(true);
    try {
      await apiFetch<EnvironmentAccessView>(`/environments/${envId}/access/${member.userId}`, { method: "DELETE" });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["env-access", envId] }),
        queryClient.invalidateQueries({ queryKey: ["environment", envId] }),
        queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      toast.success(`Explicit grant removed for ${member.name}`);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <div className="rounded-lg border bg-background/60 p-3.5">
      <div className="flex flex-wrap items-start gap-3">
        <Avatar name={member.name} size="sm" className="mt-0.5" />
        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-[13px] font-medium">{member.name}</span>
            <ProjectRoleBadge role={member.projectRole} />
            {member.implicitAdmin ? <Badge variant="orange">Org admin · full access</Badge> : null}
          </div>
          <p className="truncate text-xs text-muted-foreground">{member.email}</p>
          <p className="mt-1.5 text-[11px] text-muted-foreground">
            Effective: <span className="font-medium text-foreground">{titleCase(member.effectiveRole)}</span>
            {member.effectiveCanReveal ? " · can reveal secrets" : " · cannot reveal secrets"}
            {member.explicitGrant ? " · explicit grant" : accessMode === "OPEN" && !member.implicitAdmin && member.projectRole === "DEVELOPER" ? " · from open environment" : ""}
          </p>
        </div>
        {eligible ? (
          <div className="flex w-full flex-col gap-2.5 sm:w-auto sm:flex-row sm:items-center">
            <div className="flex items-center gap-3 rounded-md border bg-card px-2.5 py-1.5">
              <Label htmlFor={`level-${member.userId}`} className="text-[11px] font-normal text-muted-foreground">Access</Label>
              <Select
                id={`level-${member.userId}`}
                className="h-7 w-[112px] border-0 bg-transparent px-1 text-xs shadow-none focus-visible:ring-0"
                value={level}
                disabled={viewerProjectRole || busy}
                onValueChange={(value) => { setLevel(value as EnvAccessLevel); setTouched(true); }}
                options={[
                  { value: "VIEWER", label: "Viewer" },
                  { value: "DEVELOPER", label: "Developer", disabled: viewerProjectRole },
                ]}
              />
              <span className="h-4 w-px bg-border" />
              <label
                className="flex cursor-pointer items-center gap-1.5 text-[11px] text-muted-foreground"
                title={revealPolicy === "EXPLICIT" ? undefined : "Per-member reveal requires the Explicit grants only policy"}
              >
                <Eye className="h-3 w-3" /> Reveal
                <Switch
                  checked={desiredReveal}
                  disabled={!revealAllowed || busy}
                  onCheckedChange={(checked) => { setCanReveal(checked); setTouched(true); }}
                  aria-label={revealAllowed ? `Allow ${member.name} to reveal secrets` : "Reveal is controlled by the environment policy"}
                />
              </label>
            </div>
            <div className="flex items-center gap-1.5">
              {canSave ? (
                <Button size="sm" onClick={() => void save()} loading={busy}>
                  <Save /> Save
                </Button>
              ) : null}
              {member.explicitGrant ? (
                <Button variant="ghost" size="icon-sm" onClick={() => void removeGrant()} disabled={busy} aria-label={`Remove explicit grant for ${member.name}`} title="Remove explicit grant">
                  <Trash2 className="text-muted-foreground" />
                </Button>
              ) : null}
            </div>
          </div>
        ) : null}
      </div>
      {eligible && viewerProjectRole ? (
        <p className="mt-2 text-[11px] text-muted-foreground">Project viewers are read-only and can never be granted developer or secret-reveal access.</p>
      ) : null}
    </div>
  );
}

export function EnvironmentAccessDialog({
  environmentId,
  open,
  onOpenChange,
}: {
  environmentId: string | null;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const [accessMode, setAccessMode] = React.useState<AccessMode>("OPEN");
  const [revealPolicy, setRevealPolicy] = React.useState<RevealPolicy>("DEVELOPERS");
  const [savingPolicy, setSavingPolicy] = React.useState(false);

  const envQuery = useQuery<EnvironmentDetail>({
    queryKey: ["environment", environmentId],
    queryFn: () => apiFetch<EnvironmentDetail>(`/environments/${environmentId}`),
    enabled: open && !!environmentId,
  });
  const accessQuery = useQuery<EnvironmentAccessView>({
    queryKey: ["env-access", environmentId],
    queryFn: () => apiFetch<EnvironmentAccessView>(`/environments/${environmentId}/access`),
    enabled: open && !!environmentId,
    retry: false,
  });

  React.useEffect(() => {
    if (envQuery.data) {
      setAccessMode(envQuery.data.accessMode);
      setRevealPolicy(envQuery.data.revealPolicy);
    }
  }, [envQuery.data]);

  const policyDirty = !!envQuery.data && (accessMode !== envQuery.data.accessMode || revealPolicy !== envQuery.data.revealPolicy);
  const recommended = envQuery.data ? recommendedPolicy(envQuery.data.type) : null;
  const recommendedApplied = !!recommended && accessMode === recommended.accessMode && revealPolicy === recommended.revealPolicy;
  const warning = envQuery.data && policyDirty ? policyWarning(envQuery.data.type, accessMode, revealPolicy) : null;

  async function savePolicy() {
    if (!environmentId) return;
    setSavingPolicy(true);
    try {
      await apiFetch<EnvironmentDetail>(`/environments/${environmentId}`, { method: "PATCH", body: { accessMode, revealPolicy } });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["environment", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["env-access", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["projects"] }),
        queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
      ]);
      toast.success("Environment access policy updated");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setSavingPolicy(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="xl">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <ShieldCheck className="h-[18px] w-[18px] text-primary" /> Access &amp; secret policy
            {accessQuery.data ? <span className="font-normal text-muted-foreground">· {accessQuery.data.environmentName}</span> : null}
          </DialogTitle>
          <DialogDescription>
            Who can read, write, and reveal secrets. Changes apply immediately.
          </DialogDescription>
        </DialogHeader>

        {accessQuery.isLoading || envQuery.isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-24 w-full" />
            <Skeleton className="h-16 w-full" />
            <Skeleton className="h-16 w-full" />
          </div>
        ) : accessQuery.isError || !accessQuery.data || !envQuery.data ? (
          <ErrorState message={errorMessage(accessQuery.error ?? envQuery.error)} onRetry={() => { void accessQuery.refetch(); void envQuery.refetch(); }} />
        ) : (
          <div className="space-y-5">
            <div className="rounded-lg border bg-muted/30 p-4">
              <div className="mb-3 flex items-center gap-2 text-[13px] font-semibold"><Lock className="h-3.5 w-3.5 text-primary" /> Environment policy</div>
              <div className="grid gap-3 sm:grid-cols-2">
                <div className="space-y-1.5">
                  <Label htmlFor="policy-access-mode" className="text-xs text-muted-foreground">Access mode</Label>
                  <Select
                    id="policy-access-mode"
                    value={accessMode}
                    onValueChange={(value) => setAccessMode(value as AccessMode)}
                    options={[
                      { value: "OPEN", label: "Open — all project members can read" },
                      { value: "RESTRICTED", label: "Restricted — explicit grants only" },
                    ]}
                  />
                  <p className="text-[11px] leading-relaxed text-muted-foreground">{accessModeDescription(accessMode)}</p>
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="policy-reveal" className="text-xs text-muted-foreground">Secret reveal policy</Label>
                  <Select
                    id="policy-reveal"
                    value={revealPolicy}
                    onValueChange={(value) => setRevealPolicy(value as RevealPolicy)}
                    options={[
                      { value: "DEVELOPERS", label: "Developers & admins" },
                      { value: "ADMINS", label: "Admins only" },
                      { value: "EXPLICIT", label: "Explicit grants only" },
                    ]}
                  />
                  <p className="text-[11px] leading-relaxed text-muted-foreground">{revealPolicyDescription(revealPolicy)}</p>
                </div>
              </div>
              {warning ? (
                <p className="mt-3 flex items-start gap-1.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2 text-[11px] leading-relaxed">
                  <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                  <span>{warning}</span>
                </p>
              ) : null}
              <div className="mt-3 flex flex-wrap items-center justify-between gap-2 border-t pt-3">
                <div className="flex flex-wrap items-center gap-2 text-[11px] text-muted-foreground">
                  {recommended && recommendedApplied ? (
                    <span className="inline-flex items-center gap-1 font-medium text-success">
                      <Check className="h-3.5 w-3.5" /> Recommended policy applied
                    </span>
                  ) : recommended ? (
                    <>
                      <span>Recommended: {policySummary(recommended)}</span>
                      <button
                        type="button"
                        className="font-medium text-primary hover:underline"
                        onClick={() => { setAccessMode(recommended.accessMode); setRevealPolicy(recommended.revealPolicy); }}
                      >
                        Use recommended
                      </button>
                    </>
                  ) : null}
                </div>
                <Button size="sm" onClick={() => void savePolicy()} loading={savingPolicy} disabled={!policyDirty || savingPolicy}>
                  <Save /> Save policy
                </Button>
              </div>
            </div>

            <div>
              <div className="mb-2 flex flex-wrap items-center justify-between gap-1">
                <h3 className="text-[13px] font-semibold">Explicit environment access</h3>
                <span className="text-[11px] text-muted-foreground">
                  {accessQuery.data.revealPolicy === "EXPLICIT"
                    ? "Toggle Reveal per member below."
                    : `Reveal follows the ${revealPolicyLabel(accessQuery.data.revealPolicy)} policy.`}
                </span>
              </div>
              {accessQuery.data.members.length === 0 ? (
                <EmptyState
                  className="py-8"
                  icon={<ShieldCheck className="h-5 w-5" />}
                  title="No project members to configure"
                  description="Add members to the project first. Organization owners and admins always have full access."
                />
              ) : (
                <div className="space-y-2">
                  {accessQuery.data.members.map((member) => (
                    <AccessMemberRow
                      key={member.userId}
                      member={member}
                      envId={accessQuery.data.environmentId}
                      accessMode={accessQuery.data.accessMode}
                      revealPolicy={accessQuery.data.revealPolicy}
                    />
                  ))}
                </div>
              )}
            </div>
          </div>
        )}
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>Done</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
