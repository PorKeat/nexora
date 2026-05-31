"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, ExternalLink, KeyRound, Lock, RefreshCw, RotateCw, ShieldCheck, ShieldAlert, Timer, TriangleAlert } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { AdminRequired } from "@/components/layout/admin-gate";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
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
import { apiFetch, errorMessage } from "@/lib/api";
import { canManageOrg, useActiveOrg, useAuth } from "@/lib/auth";
import { formatDate, formatRelative } from "@/lib/utils";
import type { AccessOverview, DekRotationResult, KekRewrapResult, SecurityOverview } from "@/types/api";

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
        <PageHeader eyebrow="Settings" title="Security" description="Encryption keys, secret policies, and organization security posture." />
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

  return (
    <div>
      <PageHeader
        eyebrow="Settings"
        title="Security"
        description="How Nexora encrypts secrets in this organization, which keys are active, and policies that control secret access."
        actions={<Button variant="outline" size="sm" onClick={() => { void securityQuery.refetch(); void accessQuery.refetch(); }} disabled={securityQuery.isFetching}><RefreshCw className={securityQuery.isFetching ? "animate-spin" : ""} /> Refresh</Button>}
      />

      {securityQuery.isLoading ? (
        <div className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-24 rounded-lg" />)}</div>
          <div className="grid gap-4 lg:grid-cols-2"><Skeleton className="h-72 rounded-lg" /><Skeleton className="h-72 rounded-lg" /></div>
          <Skeleton className="h-48 rounded-lg" />
        </div>
      ) : securityQuery.isError || !data ? (
        <ErrorState title="Could not load security settings" message={errorMessage(securityQuery.error)} onRetry={() => void securityQuery.refetch()} />
      ) : (
        <div className="space-y-5">
          {lastRotation ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-success/30 bg-success/[0.07] px-4 py-3 text-xs leading-relaxed">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-success" />
              <div>
                <p className="font-medium text-foreground">Data encryption key rotated successfully</p>
                <p className="mt-0.5 text-muted-foreground">
                  New active DEK <code className="font-mono">{lastRotation.newDekId}</code> wraps {lastRotation.liveSecretsReEncrypted} live secret{lastRotation.liveSecretsReEncrypted === 1 ? "" : "s"}, {lastRotation.snapshotSecretsReEncrypted} snapshot secret{lastRotation.snapshotSecretsReEncrypted === 1 ? "" : "s"}, and {lastRotation.webhookSecretsReEncrypted} webhook signing secret{lastRotation.webhookSecretsReEncrypted === 1 ? "" : "s"}. All previous secret values were re-encrypted in a single transaction.
                </p>
              </div>
            </div>
          ) : null}
          {lastRewrap ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-success/30 bg-success/[0.07] px-4 py-3 text-xs leading-relaxed">
              <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-success" />
              <span>
                <span className="font-medium text-foreground">Key re-wrap complete.</span>{" "}
                <span className="text-muted-foreground">Checked {lastRewrap.deksChecked} DEK{lastRewrap.deksChecked === 1 ? "" : "s"} under master key <code className="font-mono">{lastRewrap.activeMasterKeyId}</code>: {lastRewrap.deksRewrapped} re-wrapped, {lastRewrap.deksAlreadyUnderActiveKey} already current, {lastRewrap.mfaSecretsRewrapped} MFA secret{lastRewrap.mfaSecretsRewrapped === 1 ? "" : "s"} re-encrypted.</span>
              </span>
            </div>
          ) : null}

          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
            <Card>
              <CardContent className="p-4">
                <div className="flex items-center justify-between text-xs text-muted-foreground"><span>Your MFA</span><ShieldCheck className="h-3.5 w-3.5" /></div>
                <div className="mt-2 flex items-center gap-2">
                  {user?.mfaEnabled ? <Badge variant="success">Enabled</Badge> : <Badge variant="warning">Not enabled</Badge>}
                </div>
                <Link href="/app/settings" className="mt-2 inline-flex items-center gap-1 text-[11px] text-muted-foreground hover:text-foreground">Manage in personal settings <ExternalLink className="h-3 w-3" /></Link>
              </CardContent>
            </Card>
            <Card>
              <CardContent className="p-4">
                <div className="flex items-center justify-between text-xs text-muted-foreground"><span>Session duration policy</span><Timer className="h-3.5 w-3.5" /></div>
                <div className="mt-2 text-lg font-semibold tabular-nums">{data.sessionDurationHours} hours</div>
                <Link href="/app/organization" className="mt-2 inline-flex items-center gap-1 text-[11px] text-muted-foreground hover:text-foreground">Organization settings <ExternalLink className="h-3 w-3" /></Link>
              </CardContent>
            </Card>
            <Card>
              <CardContent className="p-4">
                <div className="flex items-center justify-between text-xs text-muted-foreground"><span>Restricted environments</span><Lock className="h-3.5 w-3.5" /></div>
                <div className="mt-2 text-lg font-semibold tabular-nums">{restrictedCount} <span className="text-xs font-normal text-muted-foreground">of {environments.length} managed</span></div>
                <Link href="/app/access" className="mt-2 inline-flex items-center gap-1 text-[11px] text-muted-foreground hover:text-foreground">Access overview <ExternalLink className="h-3 w-3" /></Link>
              </CardContent>
            </Card>
            <Card>
              <CardContent className="p-4">
                <div className="flex items-center justify-between text-xs text-muted-foreground"><span>Admin-only reveal</span><ShieldAlert className="h-3.5 w-3.5" /></div>
                <div className="mt-2 text-lg font-semibold tabular-nums">{adminRevealCount} <span className="text-xs font-normal text-muted-foreground">environment{adminRevealCount === 1 ? "" : "s"}</span></div>
                <span className="mt-2 block text-[11px] text-muted-foreground">Only admins can decrypt secrets</span>
              </CardContent>
            </Card>
          </div>

          <div className="grid gap-4 lg:grid-cols-2">
            <Card>
              <CardHeader>
                <div className="flex items-center justify-between gap-2">
                  <CardTitle className="flex items-center gap-2"><KeyRound className="h-4 w-4 text-primary" /> Master key (KEK)</CardTitle>
                  <Badge variant="orange">External secret</Badge>
                </div>
                <CardDescription>
                  The master key wraps every organization data encryption key. It is loaded from the deployment environment or a mounted secret file and is never stored in PostgreSQL, source control, logs, or returned by any API.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-4">
                <div className="rounded-lg border bg-muted/30 p-3.5">
                  <div className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">Active key id</div>
                  <div className="mt-1.5 font-mono text-sm font-semibold">{data.activeMasterKeyId}</div>
                  <div className="mt-3 text-[11px] text-muted-foreground">Key ids in the loaded keyring</div>
                  <div className="mt-1.5 flex flex-wrap gap-1.5">
                    {data.availableMasterKeyIds.map((id) => (
                      <Badge key={id} variant={id === data.activeMasterKeyId ? "orange" : "outline"} className="font-mono">{id}{id === data.activeMasterKeyId ? " · active" : ""}</Badge>
                    ))}
                  </div>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <p className="max-w-sm text-[11px] leading-relaxed text-muted-foreground">
                    Rotating the KEK: add a new <code className="font-mono">id:key</code> to <code className="font-mono">NEXORA_MASTER_KEYS</code>, set <code className="font-mono">NEXORA_ACTIVE_MASTER_KEY_ID</code>, restart, then re-wrap DEKs here. Retire the old key only after every DEK uses the new one.
                  </p>
                  <Button variant="outline" size="sm" onClick={() => setRewrapOpen(true)}><KeyRound /> Re-wrap DEKs</Button>
                </div>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <div className="flex items-center justify-between gap-2">
                  <CardTitle className="flex items-center gap-2"><Lock className="h-4 w-4 text-primary" /> Data encryption key (DEK)</CardTitle>
                  {data.activeDek ? <Badge variant="success">Active</Badge> : <Badge variant="outline">Provisioned on first secret</Badge>}
                </div>
                <CardDescription>
                  Secrets are sealed with AES-256-GCM using this organization&apos;s 256-bit DEK, a fresh 96-bit nonce, and additional authenticated data bound to the organization, purpose, and variable name.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-4">
                {data.activeDek ? (
                  <div className="rounded-lg border bg-muted/30 p-3.5">
                    <div className="text-[11px] font-medium uppercase tracking-wider text-muted-foreground">Active DEK id</div>
                    <div className="mt-1.5 break-all font-mono text-xs font-semibold">{data.activeDek.id}</div>
                    <div className="mt-2 grid gap-1 text-[11px] text-muted-foreground sm:grid-cols-2">
                      <span>Wrapped with KEK <code className="font-mono text-foreground/80">{data.activeDek.kekKeyId}</code></span>
                      <span>Created {formatRelative(data.activeDek.createdAt)}</span>
                    </div>
                  </div>
                ) : (
                  <div className="rounded-lg border border-dashed p-4 text-xs leading-relaxed text-muted-foreground">
                    No data encryption key exists yet. A DEK is generated automatically and wrapped under <code className="font-mono">{data.activeMasterKeyId}</code> when the first secret variable or webhook signing secret is stored.
                  </div>
                )}
                <div className="grid grid-cols-3 gap-2.5 text-center">
                  <div className="rounded-md border bg-background/60 px-2 py-2.5"><div className="text-lg font-semibold tabular-nums">{data.liveSecrets}</div><div className="text-[10px] text-muted-foreground">Live secrets</div></div>
                  <div className="rounded-md border bg-background/60 px-2 py-2.5"><div className="text-lg font-semibold tabular-nums">{data.snapshotSecrets}</div><div className="text-[10px] text-muted-foreground">Snapshot secrets</div></div>
                  <div className="rounded-md border bg-background/60 px-2 py-2.5"><div className="text-lg font-semibold tabular-nums">{data.webhooks}</div><div className="text-[10px] text-muted-foreground">Webhooks</div></div>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <p className="max-w-sm text-[11px] leading-relaxed text-muted-foreground">
                    Rotation creates a new DEK and re-encrypts every live secret, historical secret snapshot, and webhook signing secret in one transaction. If anything fails, nothing changes.
                  </p>
                  <Button variant="outline" size="sm" onClick={() => setRotateOpen(true)} disabled={busy !== null}><RotateCw /> Rotate DEK</Button>
                </div>
              </CardContent>
            </Card>
          </div>

          <Card>
            <CardHeader>
              <CardTitle>Key history</CardTitle>
              <CardDescription>Every DEK created for this organization. Retired keys remain wrapped and are never deleted while referenced.</CardDescription>
            </CardHeader>
            <CardContent className="p-0">
              {data.deks.length === 0 ? (
                <p className="px-5 py-8 text-center text-sm text-muted-foreground">No data encryption keys have been created yet.</p>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full min-w-[680px] text-sm">
                    <thead>
                      <tr className="border-b text-left text-[11px] uppercase tracking-wider text-muted-foreground">
                        <th className="px-5 py-2.5 font-medium">Key id</th>
                        <th className="px-4 py-2.5 font-medium">Status</th>
                        <th className="px-4 py-2.5 font-medium">Wrapped by KEK</th>
                        <th className="px-4 py-2.5 font-medium">Created</th>
                        <th className="px-4 py-2.5 font-medium">Retired</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y">
                      {data.deks.map((dek) => (
                        <tr key={dek.id} className="hover:bg-accent/30">
                          <td className="px-5 py-3 font-mono text-[11.5px]">{dek.id}</td>
                          <td className="px-4 py-3"><Badge variant={dek.status === "ACTIVE" ? "success" : "neutral"}>{dek.status === "ACTIVE" ? "Active" : "Retired"}</Badge></td>
                          <td className="px-4 py-3 font-mono text-[11.5px] text-muted-foreground">{dek.kekKeyId}</td>
                          <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{formatDate(dek.createdAt)}</td>
                          <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{dek.retiredAt ? formatDate(dek.retiredAt) : "—"}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </CardContent>
          </Card>

          <Card>
            <CardHeader className="flex-row items-start justify-between space-y-0">
              <div>
                <CardTitle>Environment secret policies</CardTitle>
                <CardDescription className="mt-1">Restricted access and reveal policies for projects you administer. Edit them from a project&apos;s Access tab.</CardDescription>
              </div>
              <Button asChild variant="outline" size="sm"><Link href="/app/access">Manage access <ExternalLink /></Link></Button>
            </CardHeader>
            <CardContent>
              {accessQuery.isLoading ? (
                <div className="space-y-2">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-10 w-full" />)}</div>
              ) : environments.length === 0 ? (
                <p className="rounded-lg border border-dashed px-4 py-6 text-center text-sm text-muted-foreground">No environments in projects you administer.</p>
              ) : (
                <div className="divide-y rounded-lg border">
                  {environments.map((env) => (
                    <div key={env.id} className="flex flex-wrap items-center gap-2.5 px-3.5 py-2.5">
                      <span className="text-[13px] font-medium">{env.name}</span>
                      <span className="text-[11px] text-muted-foreground">{env.projectName} · v{env.version}</span>
                      <span className="ml-auto flex flex-wrap gap-1.5"><AccessModeBadge mode={env.accessMode} /><RevealPolicyBadge policy={env.revealPolicy} /></span>
                    </div>
                  ))}
                </div>
              )}
              <p className="mt-3 flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
                <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                Security controls are never disabled for performance. Values are decrypted only in backend memory for authorized reveal, export, sync, comparison, rollback, or re-encryption operations.
              </p>
            </CardContent>
          </Card>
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
