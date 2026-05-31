"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Clock, KeyRound, Plus, RefreshCw, ShieldCheck, Trash2, TriangleAlert, X } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/switch";
import { CopyButton } from "@/components/ui/copy-button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { ScopeBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { cn, formatDate, formatRelative } from "@/lib/utils";
import type { ProjectDetail, ProjectPage, TokenCreated, TokenView } from "@/types/api";

function TokenStatusBadge({ token }: { token: TokenView }) {
  if (token.revokedAt) return <Badge variant="danger">Revoked</Badge>;
  if (!token.active) return <Badge variant="neutral">Expired</Badge>;
  return <Badge variant="success">Active</Badge>;
}

function CreateTokenDialog({
  open,
  onOpenChange,
  orgId,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  orgId: string;
  onCreated: (created: TokenCreated) => void;
}) {
  const queryClient = useQueryClient();
  const [name, setName] = React.useState("");
  const [scopes, setScopes] = React.useState<{ read: boolean; write: boolean }>({ read: true, write: false });
  const [projectId, setProjectId] = React.useState("");
  const [environmentId, setEnvironmentId] = React.useState("");
  const [days, setDays] = React.useState("90");
  const [submitting, setSubmitting] = React.useState(false);

  const projectsQuery = useQuery<ProjectPage>({
    queryKey: ["projects", orgId, "token-create"],
    queryFn: () => apiFetch<ProjectPage>(`/organizations/${orgId}/projects?page=0&size=48`),
    enabled: open,
  });
  const projectQuery = useQuery<ProjectDetail>({
    queryKey: ["project", projectId],
    queryFn: () => apiFetch<ProjectDetail>(`/projects/${projectId}`),
    enabled: open && !!projectId,
  });

  React.useEffect(() => {
    if (open) {
      setName("");
      setScopes({ read: true, write: false });
      setProjectId("");
      setEnvironmentId("");
      setDays("90");
    }
  }, [open]);

  React.useEffect(() => {
    setEnvironmentId("");
  }, [projectId]);

  const selectedScopes = [...(scopes.read ? ["sync:read"] : []), ...(scopes.write ? ["sync:write"] : [])];
  const expiryNumber = Number(days);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!name.trim()) {
      toast.error("Give the token a descriptive name");
      return;
    }
    if (selectedScopes.length === 0) {
      toast.error("Select at least one scope");
      return;
    }
    if (!Number.isFinite(expiryNumber) || expiryNumber < 1 || expiryNumber > 365) {
      toast.error("Expiry must be between 1 and 365 days");
      return;
    }
    setSubmitting(true);
    try {
      const created = await apiFetch<TokenCreated>("/tokens", {
        method: "POST",
        body: {
          name: name.trim(),
          organizationId: orgId,
          scopes: selectedScopes,
          projectId: projectId || undefined,
          environmentId: projectId && environmentId ? environmentId : undefined,
          expiresInDays: Math.floor(expiryNumber),
        },
      });
      await queryClient.invalidateQueries({ queryKey: ["tokens"] });
      onCreated(created);
      onOpenChange(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle>Create API token</DialogTitle>
          <DialogDescription>
            API tokens authenticate the CLI and CI/CD pipelines. They can only call sync and CLI endpoints, and always inherit your current access — if you lose project access, the token stops working too.
          </DialogDescription>
        </DialogHeader>
        <form onSubmit={submit} className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-[1fr_140px]">
            <div className="space-y-1.5">
              <Label htmlFor="token-name">Token name</Label>
              <Input id="token-name" placeholder="GitHub Actions — production deploy" autoFocus value={name} onChange={(e) => setName(e.target.value)} maxLength={100} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="token-days">Expires in (days)</Label>
              <Input id="token-days" type="number" min={1} max={365} value={days} onChange={(e) => setDays(e.target.value)} />
              <p className="text-[11px] text-muted-foreground">1–365 · prefer short-lived</p>
            </div>
          </div>

          <div className="space-y-2">
            <Label>Scopes</Label>
            <div className="grid gap-2 sm:grid-cols-2">
              <label className={cn("flex cursor-pointer items-start gap-2.5 rounded-lg border p-3 transition-colors", scopes.read ? "border-primary/40 bg-primary/[0.04]" : "hover:bg-accent/40")}>
                <Checkbox checked={scopes.read} onCheckedChange={(checked) => setScopes((s) => ({ ...s, read: checked === true }))} aria-label="sync:read scope" className="mt-0.5" />
                <span>
                  <span className="flex items-center gap-1.5 text-xs font-semibold"><ScopeBadge scope="sync:read" /></span>
                  <span className="mt-1.5 block text-[11px] leading-relaxed text-muted-foreground">Pull configuration, check status, plan pushes, and run commands with <code className="font-mono">nexora run</code>.</span>
                </span>
              </label>
              <label className={cn("flex cursor-pointer items-start gap-2.5 rounded-lg border p-3 transition-colors", scopes.write ? "border-primary/40 bg-primary/[0.04]" : "hover:bg-accent/40")}>
                <Checkbox checked={scopes.write} onCheckedChange={(checked) => setScopes((s) => ({ ...s, write: checked === true }))} aria-label="sync:write scope" className="mt-0.5" />
                <span>
                  <span className="flex items-center gap-1.5 text-xs font-semibold"><ScopeBadge scope="sync:write" /></span>
                  <span className="mt-1.5 block text-[11px] leading-relaxed text-muted-foreground">Apply pushes from <code className="font-mono">nexora push</code>. Sync writes require the token owner to also have write and reveal access.</span>
                </span>
              </label>
            </div>
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="token-project">Project binding <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Select
                id="token-project"
                value={projectId}
                onChange={(e) => setProjectId(e.target.value)}
                options={[
                  { value: "", label: "Any project I can access" },
                  ...(projectsQuery.data?.items ?? []).map((p) => ({ value: p.id, label: p.name })),
                ]}
              />
              <p className="text-[11px] text-muted-foreground">Restrict the token to one project. Recommended for CI.</p>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="token-env">Environment binding <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Select
                id="token-env"
                value={environmentId}
                disabled={!projectId}
                onChange={(e) => setEnvironmentId(e.target.value)}
                options={[
                  { value: "", label: projectId ? "Any environment in project" : "Select a project first" },
                  ...(projectQuery.data?.environments ?? []).map((e) => ({ value: e.id, label: `${e.name} · v${e.version}` })),
                ]}
              />
              <p className="text-[11px] text-muted-foreground">Bind to a single environment for the tightest scope.</p>
            </div>
          </div>

          {scopes.write ? (
            <div className="flex items-start gap-2.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-[11px] leading-relaxed">
              <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
              <span>Write-capable tokens can push configuration to every environment they cover. Use <span className="font-medium">sync:read</span> only for deployment pipelines unless they must update config.</span>
            </div>
          ) : null}

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={submitting}><KeyRound /> Create token</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

export default function TokensPage() {
  const activeOrg = useActiveOrg();
  const queryClient = useQueryClient();
  const [createOpen, setCreateOpen] = React.useState(false);
  const [created, setCreated] = React.useState<TokenCreated | null>(null);
  const [revoking, setRevoking] = React.useState<TokenView | null>(null);
  const [busy, setBusy] = React.useState(false);

  const query = useQuery<{ items: TokenView[] }>({
    queryKey: ["tokens"],
    queryFn: () => apiFetch<{ items: TokenView[] }>("/tokens"),
  });

  async function revoke() {
    if (!revoking) return;
    setBusy(true);
    try {
      await apiFetch<void>(`/tokens/${revoking.id}`, { method: "DELETE" });
      await queryClient.invalidateQueries({ queryKey: ["tokens"] });
      toast.success(`${revoking.name} revoked`);
      setRevoking(null);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  const tokens = query.data?.items ?? [];
  const activeCount = tokens.filter((t) => t.active).length;

  return (
    <div>
      <PageHeader
        title="API Tokens"
        description="Scoped, revocable bearer tokens for the Nexora CLI and CI/CD pipelines. Tokens are stored as SHA-256 hashes and shown only once at creation."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={() => void query.refetch()} disabled={query.isFetching}><RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh</Button>
            <Button size="sm" onClick={() => setCreateOpen(true)}><Plus /> Create token</Button>
          </>
        }
      />

      {created ? (
        <Card className="mb-5 border-primary/35 bg-primary/[0.04]">
          <CardContent className="p-4 sm:p-5">
            <div className="flex items-start gap-3">
              <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary"><ShieldCheck className="h-4 w-4" /></span>
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <h3 className="text-sm font-semibold">Token “{created.token.name}” created</h3>
                  <Badge variant="warning">Shown once</Badge>
                </div>
                <p className="mt-1 text-xs leading-relaxed text-muted-foreground">
                  Copy this token now and store it in your CI provider&apos;s secret store. It expires {formatDate(created.token.expiresAt)} and cannot be displayed again.
                </p>
                <div className="mt-3 flex flex-col gap-2 sm:flex-row sm:items-center">
                  <code className="min-w-0 flex-1 select-all break-all rounded-md border bg-background px-3 py-2 font-mono text-[11.5px]">{created.apiToken}</code>
                  <CopyButton value={created.apiToken} variant="default" size="default" label="Copy token" toastLabel="Token copied — store it securely" className="shrink-0" />
                </div>
                <pre className="mt-3 overflow-x-auto rounded-md border bg-[#0b0b0e] p-3 font-mono text-[11px] leading-relaxed text-neutral-300">
{`export NEXORA_API_URL="${window.location.origin.replace(":3000", ":8080")}"
export NEXORA_TOKEN="<paste token>"
nexora status`}
                </pre>
                <p className="mt-2 text-[11px] text-muted-foreground">The API URL for the CLI is typically your backend origin; when using a reverse proxy that exposes <code className="font-mono">/api/v1</code> on the dashboard origin, point the CLI there instead.</p>
              </div>
              <Button variant="ghost" size="icon-sm" onClick={() => setCreated(null)} aria-label="Dismiss token"><X /></Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      <Card className="mb-5">
        <CardHeader className="pb-3">
          <CardTitle className="text-sm">How tokens work</CardTitle>
          <CardDescription className="text-xs">
            Send tokens as <code className="rounded bg-muted px-1.5 py-0.5 font-mono text-[11px]">Authorization: Bearer nexora_…</code>. API tokens can only call <code className="rounded bg-muted px-1.5 py-0.5 font-mono text-[11px]">/api/v1/sync</code>, <code className="rounded bg-muted px-1.5 py-0.5 font-mono text-[11px]">/api/v1/cli</code>, and CLI logout — never management or reveal endpoints with a browser session.
          </CardDescription>
        </CardHeader>
        <CardContent className="grid gap-2 text-xs text-muted-foreground sm:grid-cols-3">
          <div className="rounded-md border bg-background/60 px-3 py-2.5"><span className="font-medium text-foreground">Expiring</span> · 1–365 days, enforced server-side on every request.</div>
          <div className="rounded-md border bg-background/60 px-3 py-2.5"><span className="font-medium text-foreground">Revocable</span> · revocation takes effect on the very next request.</div>
          <div className="rounded-md border bg-background/60 px-3 py-2.5"><span className="font-medium text-foreground">Access-checked</span> · owner permissions are re-evaluated live; bindings can only narrow them.</div>
        </CardContent>
      </Card>

      <Card>
        <CardContent className="p-0">
          <div className="flex items-center justify-between border-b px-4 py-3">
            <h2 className="text-sm font-semibold">Your tokens</h2>
            <span className="text-xs text-muted-foreground">{activeCount} active · {tokens.length} total</span>
          </div>
          {query.isLoading ? (
            <div className="space-y-3 p-5">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-14 w-full" />)}</div>
          ) : query.isError ? (
            <ErrorState className="border-0" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : tokens.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={<KeyRound className="h-5 w-5" />}
              title="No API tokens yet"
              description="Create a token to authenticate the CLI in scripts, or sign in through the CLI with nexora login to get a user-level CLI token automatically."
              action={<Button size="sm" onClick={() => setCreateOpen(true)}><Plus /> Create token</Button>}
            />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[900px] text-sm">
                <thead>
                  <tr className="border-b text-left text-[11px] uppercase tracking-wider text-muted-foreground">
                    <th className="px-4 py-2.5 font-medium">Token</th>
                    <th className="px-4 py-2.5 font-medium">Scopes</th>
                    <th className="px-4 py-2.5 font-medium">Binding</th>
                    <th className="px-4 py-2.5 font-medium">Expires</th>
                    <th className="px-4 py-2.5 font-medium">Last used</th>
                    <th className="px-4 py-2.5 font-medium">Status</th>
                    <th className="px-4 py-2.5 text-right font-medium">Actions</th>
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {tokens.map((token) => (
                    <tr key={token.id} className="hover:bg-accent/30">
                      <td className="px-4 py-3">
                        <div className="flex items-center gap-2">
                          <span className="text-[13px] font-medium">{token.name}</span>
                          <Badge variant={token.tokenType === "CLI" ? "blue" : "neutral"}>{token.tokenType === "CLI" ? "CLI session" : "Service"}</Badge>
                        </div>
                        <div className="mt-0.5 font-mono text-[11px] text-muted-foreground">{token.tokenPrefix}…</div>
                      </td>
                      <td className="px-4 py-3">
                        <div className="flex flex-wrap gap-1">{token.scopes.map((scope) => <ScopeBadge key={scope} scope={scope} />)}</div>
                      </td>
                      <td className="px-4 py-3 text-xs">
                        {token.projectName ? (
                          <>
                            <div className="font-medium">{token.projectName}</div>
                            <div className="text-[11px] text-muted-foreground">{token.environmentName ?? "All environments in project"}</div>
                          </>
                        ) : token.tokenType === "CLI" ? (
                          <span className="text-muted-foreground">User-level CLI token</span>
                        ) : (
                          <span className="text-muted-foreground">Any accessible project</span>
                        )}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3">
                        <div className="flex items-center gap-1.5 text-xs"><Clock className="h-3 w-3 text-muted-foreground" /> {formatDate(token.expiresAt, false)}</div>
                        <div className="mt-0.5 text-[11px] text-muted-foreground">{token.active ? formatRelative(token.expiresAt) : formatDate(token.expiresAt)}</div>
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{token.lastUsedAt ? formatRelative(token.lastUsedAt) : "Never"}</td>
                      <td className="px-4 py-3"><TokenStatusBadge token={token} /></td>
                      <td className="px-4 py-3 text-right">
                        {token.active ? (
                          <Button variant="ghost" size="sm" className="h-8 text-xs text-muted-foreground hover:text-destructive" onClick={() => setRevoking(token)}><Trash2 /> Revoke</Button>
                        ) : (
                          <span className="text-[11px] text-muted-foreground">—</span>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      <CreateTokenDialog open={createOpen} onOpenChange={setCreateOpen} orgId={activeOrg.id} onCreated={(result) => setCreated(result)} />

      <AlertDialog open={!!revoking} onOpenChange={(open) => !open && setRevoking(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Revoke “{revoking?.name}”?</AlertDialogTitle>
            <AlertDialogDescription>
              {revoking?.tokenType === "CLI"
                ? "This is a CLI session token. Revoking it signs out that CLI on the next request."
                : "Any pipeline or developer using this token will immediately receive 401 responses. This cannot be undone — create a new token instead."}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive disabled={busy} onClick={(e) => { e.preventDefault(); void revoke(); }}>
              <Trash2 className="h-4 w-4" /> Revoke token
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
