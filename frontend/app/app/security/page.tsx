"use client";

import * as React from "react";
import Link from "next/link";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, ExternalLink, KeyRound, Lock, RefreshCw, RotateCw, TriangleAlert } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { AdminRequired } from "@/components/layout/admin-gate";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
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
import { Input, Textarea } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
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
  const [connectBusy, setConnectBusy] = React.useState(false);
  const [lastRotation, setLastRotation] = React.useState<DekRotationResult | null>(null);
  const [lastRewrap, setLastRewrap] = React.useState<KekRewrapResult | null>(null);
  const [vaultAddress, setVaultAddress] = React.useState("");
  const [vaultKeyName, setVaultKeyName] = React.useState("nexora-kek");
  const [vaultTransitMount, setVaultTransitMount] = React.useState("transit");
  const [vaultNamespace, setVaultNamespace] = React.useState("");
  const [vaultToken, setVaultToken] = React.useState("");
  const [vaultCaPem, setVaultCaPem] = React.useState("");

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

  const savedVaultAddress = securityQuery.data?.vaultConnection?.address;
  const savedVaultKeyName = securityQuery.data?.vaultConnection?.keyName;
  const savedVaultTransitMount = securityQuery.data?.vaultConnection?.transitMount;
  const savedVaultNamespace = securityQuery.data?.vaultConnection?.namespace;
  React.useEffect(() => {
    if (savedVaultAddress === undefined) return;
    setVaultAddress(savedVaultAddress);
    setVaultKeyName(savedVaultKeyName || "nexora-kek");
    setVaultTransitMount(savedVaultTransitMount || "transit");
    setVaultNamespace(savedVaultNamespace ?? "");
  }, [savedVaultAddress, savedVaultKeyName, savedVaultTransitMount, savedVaultNamespace]);

  if (!isAdmin) {
    return (
      <div>
        <PageHeader title="Security" description="Encryption keys and secret policies." />
        <AdminRequired title="Security settings require organization admin access" />
      </div>
    );
  }

  const data = securityQuery.data;
  const environments = (accessQuery.data?.projects ?? []).flatMap((p) => p.environments.map((env) => ({ ...env, projectName: p.projectName })));
  const restrictedCount = environments.filter((e) => e.accessMode === "RESTRICTED").length;
  const adminRevealCount = environments.filter((e) => e.revealPolicy === "ADMINS").length;
  const providerReady = data?.keyProvider !== "unconfigured" && !data?.keyProviderError;
  const providerLabel = data?.keyProvider === "vault" ? "Vault Transit" : data?.keyProvider === "local" ? "Env / file" : "Not configured";
  const activeKeyLabel = data?.activeMasterKeyId ?? "active master key";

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

  async function connectVault(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!vaultAddress.trim()) {
      toast.error("Vault address is required");
      return;
    }
    if (!data?.vaultConnection?.tokenConfigured && !vaultToken.trim()) {
      toast.error("Vault token is required");
      return;
    }
    setConnectBusy(true);
    try {
      const result = await apiFetch<SecurityOverview>(`/organizations/${activeOrg.id}/security/key-provider/vault`, {
        method: "PUT",
        body: {
          address: vaultAddress.trim(),
          keyName: vaultKeyName.trim() || "nexora-kek",
          transitMount: vaultTransitMount.trim() || "transit",
          namespace: vaultNamespace.trim(),
          token: vaultToken.trim(),
          caCertPem: vaultCaPem,
        },
      });
      queryClient.setQueryData(["security", activeOrg.id], result);
      setVaultToken("");
      setVaultCaPem("");
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["security", activeOrg.id] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] }),
      ]);
      toast.success("Vault Transit connected. Encryption is ready.");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setConnectBusy(false);
    }
  }

  return (
    <div>
      <PageHeader
        title="Security"
        description="Encryption keys and secret policies."
        actions={
          <Button variant="outline" size="sm" onClick={() => { void securityQuery.refetch(); void accessQuery.refetch(); }} disabled={securityQuery.isFetching}>
            <RefreshCw className={securityQuery.isFetching ? "animate-spin" : ""} /> Refresh
          </Button>
        }
      />

      {securityQuery.isLoading ? (
        <div className="space-y-4">
          <Skeleton className="h-[72px] rounded-lg" />
          <div className="grid gap-4 lg:grid-cols-2">
            <Skeleton className="h-64 rounded-lg" />
            <Skeleton className="h-64 rounded-lg" />
          </div>
          <Skeleton className="h-48 rounded-lg" />
        </div>
      ) : securityQuery.isError || !data ? (
        <ErrorState title="Could not load security settings" message={errorMessage(securityQuery.error)} onRetry={() => void securityQuery.refetch()} />
      ) : (
        <div className="space-y-4">
          {lastRotation ? (
            <div className="flex items-center gap-2.5 rounded-lg border border-success/30 bg-success/[0.06] px-4 py-3 text-xs">
              <CheckCircle2 className="h-4 w-4 shrink-0 text-success" />
              <span>
                DEK rotated to <code className="font-mono">{lastRotation.newDekId}</code> — {lastRotation.liveSecretsReEncrypted} live, {lastRotation.snapshotSecretsReEncrypted} snapshot, {lastRotation.webhookSecretsReEncrypted} webhook secret{lastRotation.webhookSecretsReEncrypted === 1 ? "" : "s"} re-encrypted.
              </span>
            </div>
          ) : null}
          {lastRewrap ? (
            <div className="flex items-center gap-2.5 rounded-lg border border-success/30 bg-success/[0.06] px-4 py-3 text-xs">
              <CheckCircle2 className="h-4 w-4 shrink-0 text-success" />
              <span>
                Re-wrap complete under <code className="font-mono">{lastRewrap.activeMasterKeyId}</code> — {lastRewrap.deksRewrapped} updated, {lastRewrap.deksAlreadyUnderActiveKey} already current.
              </span>
            </div>
          ) : null}

          <Card>
            <CardContent className="grid grid-cols-2 gap-4 p-4 sm:grid-cols-4">
              <div>
                <div className="text-[11px] text-muted-foreground">Your MFA</div>
                <div className="mt-1.5">{user?.mfaEnabled ? <Badge variant="success">Enabled</Badge> : <Badge variant="warning">Off</Badge>}</div>
              </div>
              <div>
                <div className="text-[11px] text-muted-foreground">Session duration</div>
                <div className="mt-1.5 text-sm font-semibold tabular-nums">{data.sessionDurationHours} hours</div>
              </div>
              <div>
                <div className="text-[11px] text-muted-foreground">Restricted environments</div>
                <div className="mt-1.5 text-sm font-semibold tabular-nums">{restrictedCount} of {environments.length}</div>
              </div>
              <div>
                <div className="text-[11px] text-muted-foreground">Admin-only reveal</div>
                <div className="mt-1.5 text-sm font-semibold tabular-nums">{adminRevealCount} environment{adminRevealCount === 1 ? "" : "s"}</div>
              </div>
            </CardContent>
          </Card>

          {data.keyProviderError ? (
            <div className="flex items-start gap-2.5 rounded-lg border border-destructive/30 bg-destructive/[0.06] px-4 py-3 text-xs">
              <TriangleAlert className="mt-0.5 h-4 w-4 shrink-0 text-destructive" />
              <div>
                <div className="font-medium text-destructive">Vault connection unavailable</div>
                <p className="mt-0.5 text-muted-foreground">{data.keyProviderError}</p>
              </div>
            </div>
          ) : null}

          {data.vaultEditable ? (
            <Card>
              <CardHeader className="flex-row items-center justify-between space-y-0 border-b">
                <CardTitle className="flex items-center gap-2"><Lock className="h-4 w-4 text-primary" /> Vault connection</CardTitle>
                <Badge variant={data.keyProvider === "vault" ? "success" : data.keyProviderError ? "danger" : "warning"}>
                  {data.keyProvider === "vault" ? "Connected" : data.keyProviderError ? "Needs attention" : "Not configured"}
                </Badge>
              </CardHeader>
              <CardContent className="space-y-4 p-4 sm:p-5">
                <p className="text-xs text-muted-foreground">
                  Connect HashiCorp Vault or OpenBao Transit as the root key provider. Nexora validates the token and Transit key before saving. The token is stored on the backend data volume and never returned by the API.
                </p>
                <form className="space-y-4" onSubmit={connectVault} noValidate>
                  <div className="grid gap-4 md:grid-cols-2">
                    <div className="space-y-1.5 md:col-span-2">
                      <Label htmlFor="vault-address">Vault address</Label>
                      <Input
                        id="vault-address"
                        value={vaultAddress}
                        onChange={(event) => setVaultAddress(event.target.value)}
                        placeholder="https://vault.example.com:8200"
                        autoComplete="off"
                        spellCheck={false}
                      />
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="vault-key-name">Transit key name</Label>
                      <Input
                        id="vault-key-name"
                        value={vaultKeyName}
                        onChange={(event) => setVaultKeyName(event.target.value)}
                        placeholder="nexora-kek"
                        autoComplete="off"
                        spellCheck={false}
                      />
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="vault-mount">Transit mount</Label>
                      <Input
                        id="vault-mount"
                        value={vaultTransitMount}
                        onChange={(event) => setVaultTransitMount(event.target.value)}
                        placeholder="transit"
                        autoComplete="off"
                        spellCheck={false}
                      />
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="vault-namespace">Namespace <span className="font-normal text-muted-foreground">(optional)</span></Label>
                      <Input
                        id="vault-namespace"
                        value={vaultNamespace}
                        onChange={(event) => setVaultNamespace(event.target.value)}
                        placeholder="Vault Enterprise namespace"
                        autoComplete="off"
                        spellCheck={false}
                      />
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="vault-token">Vault token</Label>
                      <Input
                        id="vault-token"
                        type="password"
                        value={vaultToken}
                        onChange={(event) => setVaultToken(event.target.value)}
                        placeholder={data.vaultConnection?.tokenConfigured ? "Leave blank to keep the saved token" : "Scoped Vault token"}
                        autoComplete="new-password"
                        spellCheck={false}
                      />
                      <p className="text-[11px] text-muted-foreground">
                        Needs <code className="font-mono">read</code> on <code className="font-mono">transit/keys/&lt;name&gt;</code> and <code className="font-mono">update</code> on encrypt/decrypt.
                      </p>
                    </div>
                    <div className="space-y-1.5 md:col-span-2">
                      <Label htmlFor="vault-ca">CA certificate <span className="font-normal text-muted-foreground">(optional PEM)</span></Label>
                      <Textarea
                        id="vault-ca"
                        value={vaultCaPem}
                        onChange={(event) => setVaultCaPem(event.target.value)}
                        rows={3}
                        placeholder={data.vaultConnection?.caConfigured ? "Leave blank to keep the saved CA certificate" : "-----BEGIN CERTIFICATE-----"}
                        className="font-mono text-xs"
                        spellCheck={false}
                      />
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center justify-between gap-3 border-t pt-4">
                    <p className="text-[11px] text-muted-foreground">
                      {data.keyProvider === "vault"
                        ? "Updating the connection keeps existing DEKs readable. Run Re-wrap DEKs if you change the key name or key version."
                        : "After connecting, create projects and environments normally. The first DEK is generated automatically."}
                    </p>
                    <Button type="submit" size="sm" loading={connectBusy} disabled={connectBusy}>
                      <KeyRound /> {data.keyProvider === "vault" ? "Save connection" : "Connect Vault"}
                    </Button>
                  </div>
                </form>
              </CardContent>
            </Card>
          ) : null}

          <div className="grid gap-4 lg:grid-cols-2">
            <Card>
              <CardHeader className="flex-row items-center justify-between space-y-0 border-b">
                <CardTitle className="flex items-center gap-2"><KeyRound className="h-4 w-4 text-primary" /> Master key (KEK)</CardTitle>
                <Badge variant={data.keyProvider === "vault" ? "success" : data.keyProvider === "local" ? "orange" : "warning"}>
                  {providerLabel}
                </Badge>
              </CardHeader>
              <CardContent className="space-y-4 p-4 sm:p-5">
                <div className="rounded-lg border bg-muted/30 p-3.5">
                  <div className="text-[11px] text-muted-foreground">Active key id</div>
                  <div className="mt-1 font-mono text-sm font-semibold">{data.activeMasterKeyId ?? "—"}</div>
                  {data.vaultConnection ? (
                    <div className="mt-2 flex flex-wrap gap-x-3 gap-y-1 text-[11px] text-muted-foreground">
                      <span>Vault <code className="font-mono">{data.vaultConnection.address}</code></span>
                      <span>Key <code className="font-mono">{data.vaultConnection.keyName}</code></span>
                    </div>
                  ) : null}
                  {data.availableMasterKeyIds.length > 0 ? (
                    <div className="mt-3 flex flex-wrap gap-1.5">
                      {data.availableMasterKeyIds.map((id) => (
                        <Badge key={id} variant={id === data.activeMasterKeyId ? "orange" : "outline"} className="font-mono">
                          {id}{id === data.activeMasterKeyId ? " · active" : ""}
                        </Badge>
                      ))}
                    </div>
                  ) : null}
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3 border-t pt-4">
                  <p className="text-[11px] text-muted-foreground">
                    {data.keyProvider === "vault"
                      ? "Wrapped inside Vault Transit. Re-wrap after migrating keys, rotating the Transit key, or changing the key name."
                      : data.keyProvider === "local"
                        ? <>Rotate via <code className="font-mono">NEXORA_MASTER_KEYS</code>, restart, then re-wrap.</>
                        : "Connect Vault above to enable secret encryption."}
                  </p>
                  <Button variant="outline" size="sm" onClick={() => setRewrapOpen(true)} disabled={!providerReady}><KeyRound /> Re-wrap DEKs</Button>
                </div>
              </CardContent>
            </Card>

            <Card>
              <CardHeader className="flex-row items-center justify-between space-y-0 border-b">
                <CardTitle className="flex items-center gap-2"><Lock className="h-4 w-4 text-primary" /> Data encryption key (DEK)</CardTitle>
                {data.activeDek ? <Badge variant="success">Active</Badge> : <Badge variant="outline">Not created</Badge>}
              </CardHeader>
              <CardContent className="space-y-4 p-4 sm:p-5">
                {data.activeDek ? (
                  <div className="rounded-lg border bg-muted/30 p-3.5">
                    <div className="text-[11px] text-muted-foreground">Active DEK id</div>
                    <div className="mt-1 break-all font-mono text-xs font-semibold">{data.activeDek.id}</div>
                    <div className="mt-2 flex flex-wrap gap-x-3 gap-y-1 text-[11px] text-muted-foreground">
                      <span>KEK <code className="font-mono">{data.activeDek.kekKeyId}</code></span>
                      <span>Created {formatRelative(data.activeDek.createdAt)}</span>
                    </div>
                  </div>
                ) : (
                  <div className="rounded-lg border border-dashed p-4 text-xs text-muted-foreground">
                    Created automatically when the first secret is stored.
                  </div>
                )}
                <div className="grid grid-cols-3 gap-2 text-center">
                  <div className="rounded-md border bg-background/60 px-2 py-2">
                    <div className="text-base font-semibold tabular-nums">{data.liveSecrets}</div>
                    <div className="text-[10px] text-muted-foreground">Live secrets</div>
                  </div>
                  <div className="rounded-md border bg-background/60 px-2 py-2">
                    <div className="text-base font-semibold tabular-nums">{data.snapshotSecrets}</div>
                    <div className="text-[10px] text-muted-foreground">Snapshots</div>
                  </div>
                  <div className="rounded-md border bg-background/60 px-2 py-2">
                    <div className="text-base font-semibold tabular-nums">{data.webhooks}</div>
                    <div className="text-[10px] text-muted-foreground">Webhooks</div>
                  </div>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3 border-t pt-4">
                  <p className="text-[11px] text-muted-foreground">Rotation re-encrypts every secret atomically.</p>
                  <Button variant="outline" size="sm" onClick={() => setRotateOpen(true)} disabled={busy !== null || !providerReady}><RotateCw /> Rotate DEK</Button>
                </div>
              </CardContent>
            </Card>
          </div>

          <Card>
            <CardHeader className="flex-row items-center justify-between space-y-0 border-b">
              <CardTitle>Key history</CardTitle>
              <Badge variant="outline">{data.deks.length} key{data.deks.length === 1 ? "" : "s"}</Badge>
            </CardHeader>
            <CardContent className="p-0">
              {data.deks.length === 0 ? (
                <p className="px-4 py-8 text-center text-sm text-muted-foreground">No keys yet.</p>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full min-w-[620px] text-sm">
                    <thead>
                      <tr className="border-b bg-muted/40 text-left text-[11px] text-muted-foreground">
                        <th className="px-4 py-2.5 font-medium">Key id</th>
                        <th className="px-4 py-2.5 font-medium">Status</th>
                        <th className="px-4 py-2.5 font-medium">KEK</th>
                        <th className="px-4 py-2.5 font-medium">Created</th>
                        <th className="px-4 py-2.5 font-medium">Retired</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y">
                      {data.deks.map((dek) => (
                        <tr key={dek.id} className="hover:bg-accent/30">
                          <td className="px-4 py-3 font-mono text-[11.5px]">{dek.id}</td>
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
            <CardHeader className="flex-row items-center justify-between space-y-0 border-b">
              <CardTitle>Environment secret policies</CardTitle>
              <Button asChild variant="outline" size="sm"><Link href="/app/access">Manage access <ExternalLink /></Link></Button>
            </CardHeader>
            <CardContent className="p-0">
              {accessQuery.isLoading ? (
                <div className="space-y-2 p-4">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-9 w-full" />)}</div>
              ) : environments.length === 0 ? (
                <p className="px-4 py-8 text-center text-sm text-muted-foreground">No environments yet.</p>
              ) : (
                <div className="divide-y">
                  {environments.map((env) => (
                    <div key={env.id} className="flex flex-wrap items-center gap-2 px-4 py-3">
                      <span className="text-[13px] font-medium">{env.name}</span>
                      <span className="text-[11px] text-muted-foreground">{env.projectName} · v{env.version}</span>
                      <span className="ml-auto flex flex-wrap gap-1.5"><AccessModeBadge mode={env.accessMode} /><RevealPolicyBadge policy={env.revealPolicy} /></span>
                    </div>
                  ))}
                </div>
              )}
            </CardContent>
          </Card>
        </div>
      )}

      <AlertDialog open={rotateOpen} onOpenChange={setRotateOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Rotate data encryption key?</AlertDialogTitle>
            <AlertDialogDescription>
              A new 256-bit DEK is wrapped under master key <code className="font-mono">{activeKeyLabel}</code> and becomes active. Every live secret in your organization is decrypted in memory and re-encrypted with a new nonce, and every historical secret snapshot is re-encrypted with the new key — all inside one database transaction on a locked organization row. If any step fails, the rotation rolls back.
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
            <AlertDialogTitle>Re-wrap DEKs under {activeKeyLabel}?</AlertDialogTitle>
            <AlertDialogDescription>
              Each data encryption key currently wrapped by an older or different master key is unwrapped and re-wrapped under the active master key <code className="font-mono">{activeKeyLabel}</code>. Secret ciphertext is not modified. DEKs already wrapped under the active key are left untouched.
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
