"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Eye, Lock, Save, ShieldCheck, Trash2 } from "lucide-react";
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

function AccessMemberRow({
  member,
  envId,
  accessMode,
}: {
  member: ProjectMemberEnvAccess;
  envId: string;
  accessMode: AccessMode;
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
  const differsFromGrant = member.explicitGrant
    ? level !== member.explicitGrant.accessLevel || canReveal !== member.explicitGrant.canRevealSecrets
    : true;
  const canSave = eligible && (touched || differsFromGrant) && !busy;

  async function save() {
    setBusy(true);
    try {
      await apiFetch<EnvironmentAccessView>(`/environments/${envId}/access/${member.userId}`, {
        method: "PUT",
        body: { accessLevel: level, canRevealSecrets: canReveal },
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
              <label className="flex cursor-pointer items-center gap-1.5 text-[11px] text-muted-foreground">
                <Eye className="h-3 w-3" /> Reveal
                <Switch
                  checked={canReveal}
                  disabled={viewerProjectRole || busy}
                  onCheckedChange={(checked) => { setCanReveal(checked); setTouched(true); }}
                  aria-label={`Allow ${member.name} to reveal secrets`}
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
            Control who can read or write this environment and who is allowed to reveal its encrypted secrets. Changes apply immediately.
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
                  <p className="text-[11px] leading-relaxed text-muted-foreground">
                    {accessMode === "OPEN" ? "Any project member can read. Developers and admins can write." : "Only project admins and explicitly granted members can see this environment."}
                  </p>
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="policy-reveal" className="text-xs text-muted-foreground">Secret reveal policy</Label>
                  <Select
                    id="policy-reveal"
                    value={revealPolicy}
                    onValueChange={(value) => setRevealPolicy(value as RevealPolicy)}
                    options={[
                      { value: "DEVELOPERS", label: "Developers & admins with write access" },
                      { value: "ADMINS", label: "Project admins only" },
                      { value: "EXPLICIT", label: "Explicit per-member reveal grants" },
                    ]}
                  />
                  <p className="text-[11px] leading-relaxed text-muted-foreground">
                    {revealPolicy === "DEVELOPERS" && "Developers with developer access to this environment can reveal secrets."}
                    {revealPolicy === "ADMINS" && "Only project and organization admins can reveal secrets."}
                    {revealPolicy === "EXPLICIT" && "Only members explicitly granted “Reveal” below (plus admins) can reveal secrets."}
                  </p>
                </div>
              </div>
              <div className="mt-3 flex justify-end">
                <Button size="sm" onClick={() => void savePolicy()} loading={savingPolicy} disabled={!policyDirty || savingPolicy}>
                  <Save /> Save policy
                </Button>
              </div>
            </div>

            <div>
              <div className="mb-2 flex items-center justify-between">
                <h3 className="text-[13px] font-semibold">Explicit environment access</h3>
                <span className="text-[11px] text-muted-foreground">Explicit grants only narrow or extend within project roles</span>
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
                    <AccessMemberRow key={member.userId} member={member} envId={accessQuery.data.environmentId} accessMode={accessQuery.data.accessMode} />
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
