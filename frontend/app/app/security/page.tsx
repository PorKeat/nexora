"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, Clock, ExternalLink, EyeOff, KeyRound, Layers, Lock, RefreshCw, RotateCw, ShieldCheck, TriangleAlert, Unlock } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/dialog";
import { ErrorState, Skeleton, Spinner } from "@/components/ui/feedback";
import { AccessModeBadge, RevealPolicyBadge } from "@/components/domain";
import { AdminRequired } from "@/components/layout/admin-gate";
import { SettingsCard, SettingsCardHeader, SettingsHero, SettingsIconTile, SettingsStat } from "@/components/layout/settings-shell";
import { apiFetch, errorMessage } from "@/lib/api";
import { canManageOrg, useActiveOrg, useAuth } from "@/lib/auth";
import { cn, formatDate, formatRelative } from "@/lib/utils";
import type { AccessOverview, DekRotationResult, KekRewrapResult, SecurityOverview } from "@/types/api";

function FlowStage({
  icon: Icon,
  title,
  detail,
  mono,
}: {
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  detail: string;
  mono?: boolean;
}) {
  return (
    <div className="min-w-0 rounded-xl border border-border/70 bg-background/60 px-3 py-2.5 backdrop-blur">
      <div className="flex items-center gap-1.5 text-[10.5px] font-medium text-muted-foreground">
        <Icon className="h-3 w-3 text-primary" /> {title}
      </div>
      <div className={cn("mt-1 truncate text-[12px] font-medium text-foreground", mono && "font-mono text-[11px]")} title={detail}>
        {detail}
      </div>
    </div>
  );
}

export default function SecuritySettingsPage() {
  const activeOrg = useActiveOrg();
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const isAdmin = canManageOrg(activeOrg.role);
  const [rotateOpen, setRotateOpen] = React.useState(false);
  const [rewrapOpen, setRewrapOpen] = React.useState(false);
  const [busy, setBusy] = React.useState<"rotate" | "rewrap" | null>(null);
  const [lastRotation, setLastRotation] = React.useState<DekRotationResult | null>(null);
  const [lastRewrap, setLastRewrap] = React.useState<KekRewrapResult | null>(null);

  const securityQuery = useQuery<SecurityOverview>({
    queryKey: ["security", activeOrg.id],
    queryFn: () => apiFetch<SecurityOverview>(`/organizations/${activeOrg.id}/security`),
    enabled: isAdmin,
  });
  const accessQuery = useQuery<AccessOverview>({
    queryKey: ["access-overview", activeOrg.id],
    queryFn: () => apiFetch<AccessOverview>(`/organizations/${activeOrg.id}/access`),
    enabled: isAdmin,
  });

  if (!isAdmin) {
    return (
      <div>
        <SettingsHero
          active="security"
          icon={ShieldCheck}
          title="Security"
          description="Encryption keys, secret policies, and organization security posture."
        />
        <AdminRequired title="Security settings require organization admin access" />
      </div>
    );
  }

  const data = securityQuery.data;
  const environments = (accessQuery.data?.projects ?? []).flatMap((p) => p.environments.map((env) => ({ ...env, projectName: p.projectName })));
  const restrictedCount = environments.filter((e) => e.accessMode === "RESTRICTED").length;
  const adminRevealCount = environments.filter((e) => e.revealPolicy === "ADMINS").length;

  async function rotateDek() {
    setBusy("rotate");
    try {
      const result = await apiFetch<DekRotationResult>(`/organizations/${activeOrg.id}/security/rotate-dek`, { method: "POST" });
      setLastRotation(result);
      setRotateOpen(false);
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["security", activeOrg.id] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] }),
        queryClient.invalidateQueries({ queryKey: ["project-activity"] }),
      ]);
      toast.success(`Data encryption key rotated. Re-encrypted ${result.liveSecretsReEncrypted} live and ${result.snapshotSecretsReEncrypted} snapshot secrets.`);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(null);
    }
  }

  async function rewrapDeks() {
    setBusy("rewrap");
    try {
      const result = await apiFetch<KekRewrapResult>(`/organizations/${activeOrg.id}/security/rewrap-deks`, { method: "POST" });
      setLastRewrap(result);
      setRewrapOpen(false);
      await queryClient.invalidateQueries({ queryKey: ["security", activeOrg.id] });
      toast.success(result.deksRewrapped > 0 ? `Re-wrapped ${result.deksRewrapped} data encryption key${result.deksRewrapped === 1 ? "" : "s"}` : "All data encryption keys already use the active master key");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(null);
    }
  }

  const sealedValues = data ? data.liveSecrets + data.snapshotSecrets : 0;

  return (
    <div>
      <SettingsHero
        active="security"
        icon={ShieldCheck}
        title="Security"
        description="How Nexora encrypts secrets in this organization, which keys are active, and the policies that control secret access."
        meta={
          <Badge variant="success" className="gap-1.5">
            <span className="h-1.5 w-1.5 rounded-full bg-success shadow-[0_0_8px_hsl(var(--success))]" /> AES-256-GCM
          </Badge>
        }
        actions={
          <Button variant="outline" size="sm" onClick={() => { void securityQuery.refetch(); void accessQuery.refetch(); }} disabled={securityQuery.isFetching}>
            <RefreshCw className={securityQuery.isFetching ? "animate-spin" : ""} /> Refresh
          </Button>
        }
      />

      {securityQuery.isLoading ? (
        <div className="space-y-5">
          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
            {Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-[112px] rounded-xl" />)}
          </div>
          <Skeleton className="h-36 rounded-2xl" />
          <div className="grid gap-5 lg:grid-cols-2">
            <Skeleton className="h-[330px] rounded-2xl" />
            <Skeleton className="h-[330px] rounded-2xl" />
          </div>
          <Skeleton className="h-56 rounded-2xl" />
        </div>
      ) : securityQuery.isError || !data ? (
        <ErrorState title="Could not load security settings" message={errorMessage(securityQuery.error)} onRetry={() => void securityQuery.refetch()} />
      ) : (
        <div className="space-y-5">
          {lastRotation ? (
            <div className="relative overflow-hidden rounded-2xl border border-success/30 bg-success/[0.06] p-4">
              <div aria-hidden className="pointer-events-none absolute -right-10 -top-16 h-40 w-40 rounded-full bg-success/10 blur-2xl" />
              <div className="relative flex items-start gap-3 text-xs leading-relaxed">
                <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-success/30 bg-success/10 text-success">
                  <CheckCircle2 className="h-4 w-4" />
                </span>
                <div>
                  <p className="text-[13px] font-medium text-foreground">Data encryption key rotated successfully</p>
                  <p className="mt-1 text-muted-foreground">
                    New active DEK <code className="rounded border border-border/70 bg-background/60 px-1.5 py-0.5 font-mono text-[11px]">{lastRotation.newDekId}</code> wraps {lastRotation.liveSecretsReEncrypted} live secret{lastRotation.liveSecretsReEncrypted === 1 ? "" : "s"}, {lastRotation.snapshotSecretsReEncrypted} snapshot secret{lastRotation.snapshotSecretsReEncrypted === 1 ? "" : "s"}, and {lastRotation.webhookSecretsReEncrypted} webhook signing secret{lastRotation.webhookSecretsReEncrypted === 1 ? "" : "s"}. Every previous value was re-encrypted in a single transaction.
                  </p>
                </div>
              </div>
            </div>
          ) : null}
          {lastRewrap ? (
            <div className="relative overflow-hidden rounded-2xl border border-success/30 bg-success/[0.06] p-4">
              <div aria-hidden className="pointer-events-none absolute -right-10 -top-16 h-40 w-40 rounded-full bg-success/10 blur-2xl" />
              <div className="relative flex items-start gap-3 text-xs leading-relaxed">
                <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-lg border border-success/30 bg-success/10 text-success">
                  <CheckCircle2 className="h-4 w-4" />
                </span>
                <div>
                  <p className="text-[13px] font-medium text-foreground">Key re-wrap complete</p>
                  <p className="mt-1 text-muted-foreground">
                    Checked {lastRewrap.deksChecked} DEK{lastRewrap.deksChecked === 1 ? "" : "s"} under master key <code className="rounded border border-border/70 bg-background/60 px-1.5 py-0.5 font-mono text-[11px]">{lastRewrap.activeMasterKeyId}</code>: {lastRewrap.deksRewrapped} re-wrapped, {lastRewrap.deksAlreadyUnderActiveKey} already current, {lastRewrap.mfaSecretsRewrapped} MFA secret{lastRewrap.mfaSecretsRewrapped === 1 ? "" : "s"} re-encrypted.
                  </p>
                </div>
              </div>
            </div>
          ) : null}

          <div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-4">
            <SettingsStat
              label="Your MFA"
              value={
                user?.mfaEnabled ? (
                  <Badge variant="success" className="px-2 py-1 text-[11px]">Enabled</Badge>
                ) : (
                  <Badge variant="warning" className="px-2 py-1 text-[11px]">Not enabled</Badge>
                )
              }
              hint={user?.mfaEnabled ? "Second factor is active on your account" : "Add an authenticator app for sign-in"}
              icon={ShieldCheck}
              tone={user?.mfaEnabled ? "emerald" : "amber"}
              href="/app/settings"
              actionLabel="Manage in personal settings"
            />
            <SettingsStat
              label="Session duration policy"
              value={<>{data.sessionDurationHours}<span className="ml-1 text-[12px] font-normal text-muted-foreground">hours</span></>}
              hint="Applied to every new sign-in"
              icon={Clock}
              tone="sky"
              href="/app/organization"
              actionLabel="Organization settings"
            />
            <SettingsStat
              label="Restricted environments"
              value={<>{restrictedCount}<span className="ml-1 text-[12px] font-normal text-muted-foreground">of {environments.length}</span></>}
              hint="Require explicit grants for developers"
              icon={Lock}
              tone="primary"
              href="/app/access"
              actionLabel="Access overview"
            />
            <SettingsStat
              label="Admin-only reveal"
              value={<>{adminRevealCount}<span className="ml-1 text-[12px] font-normal text-muted-foreground">environment{adminRevealCount === 1 ? "" : "s"}</span></>}
              hint="Only admins can decrypt these secrets"
              icon={EyeOff}
              tone="violet"
            />
          </div>

          <SettingsCard>
            <div className="relative overflow-hidden p-5">
              <div aria-hidden className="pointer-events-none absolute -right-16 -top-24 h-56 w-56 rounded-full bg-primary/[0.12] blur-3xl" />
              <div className="relative flex flex-col gap-5 xl:flex-row xl:items-center xl:justify-between">
                <div className="max-w-sm">
                  <div className="flex items-center gap-1.5 text-[11px] font-medium text-primary">
                    <ShieldCheck className="h-3.5 w-3.5" /> Encryption at rest
                  </div>
                  <h2 className="mt-1.5 text-[16px] font-semibold tracking-[-0.02em]">Two-layer envelope encryption</h2>
                  <p className="mt-1.5 text-xs leading-relaxed text-muted-foreground">
                    Plaintext exists only in backend memory during an authorized operation. Every stored value stays sealed under this organization&apos;s key hierarchy.
                  </p>
                </div>
                <div className="grid flex-1 gap-2 sm:grid-cols-2 xl:max-w-3xl xl:grid-cols-4">
                  <FlowStage icon={KeyRound} title="Secret value" detail="Plaintext in memory only" />
                  <FlowStage icon={Lock} title="AES-256-GCM" detail="Fresh nonce + AAD" />
                  <FlowStage icon={ShieldCheck} title="Organization DEK" detail={data.activeDek ? `${sealedValues} sealed value${sealedValues === 1 ? "" : "s"}` : "Provisioned on first secret"} />
                  <FlowStage icon={KeyRound} title="Master KEK" detail={data.activeMasterKeyId} mono />
                </div>
              </div>
            </div>
          </SettingsCard>

          <div className="grid gap-5 lg:grid-cols-2">
            <SettingsCard className="flex flex-col">
              <SettingsCardHeader
                icon={KeyRound}
                title="Master key (KEK)"
                description="The master key wraps every organization data encryption key. It is loaded from the deployment environment or a mounted secret file and is never stored in PostgreSQL, source control, logs, or returned by any API."
                action={<Badge variant="orange">External secret</Badge>}
              />
              <div className="flex flex-1 flex-col gap-4 p-5">
                <div className="relative overflow-hidden rounded-xl border border-border/70 bg-gradient-to-br from-muted/50 via-background/40 to-background/60 p-4">
                  <div className="flex flex-wrap items-start justify-between gap-2">
                    <div>
                      <div className="text-[11px] font-medium text-muted-foreground">Active key id</div>
                      <div className="mt-1.5 flex items-center gap-2 font-mono text-[15px] font-semibold tracking-tight">
                        <span className="h-2 w-2 rounded-full bg-success shadow-[0_0_10px_hsl(var(--success))]" />
                        {data.activeMasterKeyId}
                      </div>
                    </div>
                    <Badge variant="success">Loaded</Badge>
                  </div>
                  <div className="mt-4 border-t border-border/60 pt-3">
                    <div className="text-[11px] font-medium text-muted-foreground">Key ids in the loaded keyring ({data.availableMasterKeyIds.length})</div>
                    <div className="mt-2 flex flex-wrap gap-1.5">
                      {data.availableMasterKeyIds.map((id) => (
                        <Badge key={id} variant={id === data.activeMasterKeyId ? "orange" : "outline"} className="font-mono">
                          {id}{id === data.activeMasterKeyId ? " · active" : ""}
                        </Badge>
                      ))}
                    </div>
                  </div>
                </div>
                <div className="mt-auto flex flex-col gap-3 border-t border-border/60 pt-4 sm:flex-row sm:items-end sm:justify-between">
                  <p className="max-w-sm text-[11px] leading-relaxed text-muted-foreground">
                    Rotating the KEK: add a new <code className="font-mono">id:key</code> to <code className="font-mono">NEXORA_MASTER_KEYS</code>, set <code className="font-mono">NEXORA_ACTIVE_MASTER_KEY_ID</code>, restart, then re-wrap DEKs here. Retire the old key only after every DEK uses the new one.
                  </p>
                  <Button variant="outline" size="sm" className="shrink-0" onClick={() => setRewrapOpen(true)}>
                    <KeyRound /> Re-wrap DEKs
                  </Button>
                </div>
              </div>
            </SettingsCard>

            <SettingsCard className="flex flex-col">
              <SettingsCardHeader
                icon={Lock}
                tone="violet"
                title="Data encryption key (DEK)"
                description="Secrets are sealed with AES-256-GCM using this organization's 256-bit DEK, a fresh 96-bit nonce, and additional authenticated data bound to the organization, purpose, and variable name."
                action={data.activeDek ? <Badge variant="success">Active</Badge> : <Badge variant="outline">Provisioned on first secret</Badge>}
              />
              <div className="flex flex-1 flex-col gap-4 p-5">
                {data.activeDek ? (
                  <div className="relative overflow-hidden rounded-xl border border-border/70 bg-gradient-to-br from-muted/50 via-background/40 to-background/60 p-4">
                    <div className="flex flex-wrap items-start justify-between gap-2">
                      <div className="min-w-0">
                        <div className="text-[11px] font-medium text-muted-foreground">Active DEK id</div>
                        <div className="mt-1.5 break-all font-mono text-xs font-semibold">{data.activeDek.id}</div>
                      </div>
                      <Badge variant="outline" className="font-mono">KEK {data.activeDek.kekKeyId}</Badge>
                    </div>
                    <div className="mt-3 flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-border/60 pt-3 text-[11px] text-muted-foreground">
                      <span>Wrapped with KEK <code className="font-mono text-foreground/80">{data.activeDek.kekKeyId}</code></span>
                      <span className="text-muted-foreground/40">•</span>
                      <span>Created {formatRelative(data.activeDek.createdAt)}</span>
                    </div>
                  </div>
                ) : (
                  <div className="flex items-start gap-3 rounded-xl border border-dashed border-border/80 bg-muted/20 p-4 text-xs leading-relaxed text-muted-foreground">
                    <SettingsIconTile icon={Lock} tone="violet" className="h-8 w-8 rounded-lg" />
                    <span>No data encryption key exists yet. A DEK is generated automatically and wrapped under <code className="font-mono">{data.activeMasterKeyId}</code> when the first secret variable or webhook signing secret is stored.</span>
                  </div>
                )}
                <div className="grid grid-cols-3 gap-2.5 text-center">
                  {[
                    { label: "Live secrets", value: data.liveSecrets },
                    { label: "Snapshot secrets", value: data.snapshotSecrets },
                    { label: "Webhooks", value: data.webhooks },
                  ].map((item) => (
                    <div key={item.label} className="rounded-xl border border-border/70 bg-background/50 px-2 py-3">
                      <div className="text-[19px] font-semibold leading-none tabular-nums tracking-[-0.02em]">{item.value}</div>
                      <div className="mt-1.5 text-[10.5px] text-muted-foreground">{item.label}</div>
                    </div>
                  ))}
                </div>
                <div className="mt-auto flex flex-col gap-3 border-t border-border/60 pt-4 sm:flex-row sm:items-end sm:justify-between">
                  <p className="max-w-sm text-[11px] leading-relaxed text-muted-foreground">
                    Rotation creates a new DEK and re-encrypts every live secret, historical secret snapshot, and webhook signing secret in one transaction. If anything fails, nothing changes.
                  </p>
                  <Button variant="outline" size="sm" className="shrink-0" onClick={() => setRotateOpen(true)} disabled={busy !== null}>
                    <RotateCw /> Rotate DEK
                  </Button>
                </div>
              </div>
            </SettingsCard>
          </div>

          <SettingsCard>
            <SettingsCardHeader
              icon={Clock}
              tone="sky"
              title="Key history"
              description="Every DEK created for this organization. Retired keys remain wrapped and are never deleted while referenced."
              action={<Badge variant="outline">{data.deks.length} key{data.deks.length === 1 ? "" : "s"}</Badge>}
            />
            {data.deks.length === 0 ? (
              <div className="flex flex-col items-center gap-2 px-5 py-10 text-center">
                <span className="flex h-10 w-10 items-center justify-center rounded-xl border bg-muted/40 text-muted-foreground"><KeyRound className="h-4 w-4" /></span>
                <p className="text-sm text-muted-foreground">No data encryption keys have been created yet.</p>
              </div>
            ) : (
              <div className="overflow-x-auto p-2">
                <table className="w-full min-w-[680px] text-sm">
                  <thead>
                    <tr className="text-left text-[11px] text-muted-foreground">
                      <th className="rounded-l-lg bg-muted/40 px-4 py-2.5 font-medium">Key id</th>
                      <th className="bg-muted/40 px-4 py-2.5 font-medium">Status</th>
                      <th className="bg-muted/40 px-4 py-2.5 font-medium">Wrapped by KEK</th>
                      <th className="bg-muted/40 px-4 py-2.5 font-medium">Created</th>
                      <th className="rounded-r-lg bg-muted/40 px-4 py-2.5 font-medium">Retired</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-border/60">
                    {data.deks.map((dek) => (
                      <tr key={dek.id} className="transition-colors hover:bg-accent/30">
                        <td className="px-4 py-3">
                          <span className="inline-block rounded-md border border-border/70 bg-background/60 px-2 py-1 font-mono text-[11px]">{dek.id}</span>
                        </td>
                        <td className="px-4 py-3">
                          <Badge variant={dek.status === "ACTIVE" ? "success" : "neutral"}>
                            {dek.status === "ACTIVE" ? <span className="h-1.5 w-1.5 rounded-full bg-success" /> : null}
                            {dek.status === "ACTIVE" ? "Active" : "Retired"}
                          </Badge>
                        </td>
                        <td className="px-4 py-3 font-mono text-[11.5px] text-muted-foreground">{dek.kekKeyId}</td>
                        <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{formatDate(dek.createdAt)}</td>
                        <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{dek.retiredAt ? formatDate(dek.retiredAt) : "—"}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            )}
          </SettingsCard>

          <SettingsCard>
            <SettingsCardHeader
              icon={Layers}
              tone="amber"
              title="Environment secret policies"
              description="Restricted access and reveal policies across projects you administer. Edit them from a project's Access tab."
              action={
                <Button asChild variant="outline" size="sm">
                  <Link href="/app/access">Manage access <ExternalLink /></Link>
                </Button>
              }
            />
            <div className="p-5">
              {accessQuery.isLoading ? (
                <div className="grid gap-2.5 sm:grid-cols-2">{Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-16 rounded-xl" />)}</div>
              ) : environments.length === 0 ? (
                <div className="flex flex-col items-center gap-2 rounded-xl border border-dashed border-border/80 bg-muted/20 px-4 py-8 text-center">
                  <span className="flex h-9 w-9 items-center justify-center rounded-xl border bg-muted/40 text-muted-foreground"><Lock className="h-4 w-4" /></span>
                  <p className="text-sm text-muted-foreground">No environments in projects you administer.</p>
                </div>
              ) : (
                <div className="grid gap-2.5 sm:grid-cols-2">
                  {environments.map((env) => (
                    <div key={env.id} className="flex items-center gap-3 rounded-xl border border-border/70 bg-background/40 px-3.5 py-3 transition-colors hover:border-border hover:bg-accent/30">
                      <SettingsIconTile
                        icon={env.accessMode === "RESTRICTED" ? Lock : Unlock}
                        tone={env.accessMode === "RESTRICTED" ? "amber" : "sky"}
                        className="h-8 w-8 rounded-lg"
                      />
                      <div className="min-w-0 flex-1">
                        <div className="truncate text-[13px] font-medium">{env.name}</div>
                        <div className="truncate text-[11px] text-muted-foreground">{env.projectName} · v{env.version}</div>
                      </div>
                      <div className="flex shrink-0 flex-wrap justify-end gap-1.5">
                        <AccessModeBadge mode={env.accessMode} />
                        <RevealPolicyBadge policy={env.revealPolicy} />
                      </div>
                    </div>
                  ))}
                </div>
              )}
              <div className="mt-4 flex items-start gap-2.5 rounded-xl border border-warning/25 bg-warning/[0.06] px-3.5 py-3 text-[11px] leading-relaxed text-muted-foreground">
                <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                <span>Security controls are never disabled for performance. Values are decrypted only in backend memory for authorized reveal, export, sync, comparison, rollback, or re-encryption operations.</span>
              </div>
            </div>
          </SettingsCard>
        </div>
      )}

      <AlertDialog open={rotateOpen} onOpenChange={setRotateOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Rotate data encryption key?</AlertDialogTitle>
            <AlertDialogDescription>
              A new 256-bit DEK is wrapped under master key <code className="font-mono">{data?.activeMasterKeyId}</code> and becomes active. Every live secret in your organization is decrypted in memory and re-encrypted with a new nonce, and every historical secret snapshot is re-encrypted with the new key — all inside one database transaction on a locked organization row. If any step fails, the rotation rolls back.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <div className="flex items-start gap-2 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-xs leading-relaxed">
            <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
            <span>{data?.liveSecrets ?? 0} live secret{(data?.liveSecrets ?? 0) === 1 ? "" : "s"}, {data?.snapshotSecrets ?? 0} snapshot secret{(data?.snapshotSecrets ?? 0) === 1 ? "" : "s"}, and {data?.webhooks ?? 0} webhook signing secret{(data?.webhooks ?? 0) === 1 ? "" : "s"} will be re-encrypted. Large histories may take a moment.</span>
          </div>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction disabled={busy === "rotate"} onClick={(e) => { e.preventDefault(); void rotateDek(); }}>
              {busy === "rotate" ? <Spinner className="text-primary-foreground" /> : <RotateCw className="h-4 w-4" />} Rotate data encryption key
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={rewrapOpen} onOpenChange={setRewrapOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Re-wrap DEKs under {data?.activeMasterKeyId}?</AlertDialogTitle>
            <AlertDialogDescription>
              Each data encryption key currently wrapped by an older master key is unwrapped in memory and re-wrapped under the active master key <code className="font-mono">{data?.activeMasterKeyId}</code>. Secret ciphertext is not modified. DEKs already wrapped under the active key are left untouched.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction disabled={busy === "rewrap"} onClick={(e) => { e.preventDefault(); void rewrapDeks(); }}>
              {busy === "rewrap" ? <Spinner className="text-primary-foreground" /> : <KeyRound className="h-4 w-4" />} Re-wrap DEKs
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
