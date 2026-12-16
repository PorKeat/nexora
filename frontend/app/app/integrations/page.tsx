"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  Boxes,
  Check,
  ExternalLink,
  GitBranch,
  Layers,
  Plus,
  RefreshCw,
  Send,
  Ship,
  Terminal,
  Trash2,
  TriangleAlert,
  Webhook as WebhookIcon,
  X,
} from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { AdminRequired } from "@/components/layout/admin-gate";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox, Switch } from "@/components/ui/switch";
import { CopyButton } from "@/components/ui/copy-button";
import { Input } from "@/components/ui/input";
import { Select } from "@/components/ui/select";
import { CreateProjectDialog } from "@/features/projects/create-project-dialog";
import { Label } from "@/components/ui/label";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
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
import { apiFetch, errorMessage } from "@/lib/api";
import { canManageOrg, useActiveOrg } from "@/lib/auth";
import { cn, formatDate, formatRelative } from "@/lib/utils";
import type { ProjectDetail, ProjectPage, WebhookDelivery, WebhookList, WebhookView } from "@/types/api";

interface CiProvider {
  id: string;
  name: string;
  icon: React.ComponentType<{ className?: string }>;
  summary: string;
  steps: string[];
  code: string;
  filename: string;
}

interface CiContext {
  projectName: string;
  projectSlug: string;
  envName: string;
  envSlug: string;
  origin: string;
}

function buildCiProviders({ projectName, projectSlug, envName, envSlug, origin }: CiContext): CiProvider[] {
  return [
    {
      id: "github",
      name: "GitHub Actions",
      icon: GitBranch,
      summary: `Run deployments and builds for ${projectName} → ${envName} with an environment-bound, read-only token stored as a GitHub secret.`,
      steps: [
        `Create a token bound to ${projectName} → ${envName} with sync:read only.`,
        "Add NEXORA_TOKEN as a repository or environment secret.",
        `Add NEXORA_API_URL as a repository variable set to ${origin}.`,
        "Install the nexora binary on the runner (release artifact or internal package registry), then use nexora run.",
      ],
      filename: ".github/workflows/deploy.yml",
      code: `name: Deploy ${envSlug}
on:
  workflow_dispatch:
jobs:
  deploy:
    runs-on: ubuntu-latest
    environment: ${envSlug}
    steps:
      - uses: actions/checkout@v4
      # Install nexora from your release artifact / internal registry first, e.g.:
      # curl -fsSL "$NEXORA_CLI_DOWNLOAD_URL" -o /usr/local/bin/nexora && chmod +x /usr/local/bin/nexora
      - name: Deploy with synced environment
        env:
          NEXORA_API_URL: \${{ vars.NEXORA_API_URL }}
          NEXORA_TOKEN: \${{ secrets.NEXORA_TOKEN }}
        run: nexora run --env ${envSlug} -- ./scripts/deploy.sh`,
    },
    {
      id: "gitlab",
      name: "GitLab CI/CD",
      icon: Layers,
      summary: `Use masked, protected CI/CD variables and a short-lived read-only token for ${projectName} → ${envName}.`,
      steps: [
        `Create a sync:read token bound to ${projectName} → ${envName} (expire in 30–90 days).`,
        `Add NEXORA_TOKEN and NEXORA_API_URL (${origin}) as masked, protected CI/CD variables.`,
        "Use an image that includes nexora (or install it in before_script).",
      ],
      filename: ".gitlab-ci.yml",
      code: `deploy:${envSlug}:
  stage: deploy
  image: your-registry/ci-app-builder:latest  # includes nexora
  environment: ${envSlug}
  rules:
    - if: '$CI_COMMIT_BRANCH == "main"'
      when: manual
  script:
    - nexora run --env ${envSlug} -- ./scripts/deploy.sh`,
    },
    {
      id: "jenkins",
      name: "Jenkins",
      icon: Terminal,
      summary: `Bind a token for ${projectName} → ${envName} as a Jenkins credential and wrap the deployment step so secrets only exist in the child process.`,
      steps: [
        `Store the token as a Secret text credential (id: nexora-${envSlug}-token).`,
        `Restrict the credential to the ${envName} deployment job or folder.`,
        "Never echo the token or enable set -x around deployment commands that might print environment variables.",
      ],
      filename: "Jenkinsfile",
      code: `pipeline {
  agent any
  stages {
    stage('Deploy ${envName}') {
      steps {
        withCredentials([string(credentialsId: 'nexora-${envSlug}-token', variable: 'NEXORA_TOKEN')]) {
          withEnv(['NEXORA_API_URL=${origin}']) {
            sh 'nexora run --env ${envSlug} -- ./scripts/deploy.sh'
          }
        }
      }
    }
  }
}`,
    },
    {
      id: "docker",
      name: "Docker Compose",
      icon: Ship,
      summary: `Inject ${projectName} → ${envName} configuration into Compose interpolation without writing an .env file to the build workspace.`,
      steps: [
        `Reference variables in your compose file (for example DATABASE_URL from ${projectName}).`,
        "Run compose through nexora run so variables are present in the child process environment.",
        `Restrict the token to ${envName} and sync:read.`,
      ],
      filename: `deploy/docker-compose.${envSlug}.yml`,
      code: `services:
  app:
    image: your-registry/app:\${IMAGE_TAG}
    environment:
      - DATABASE_URL=\${DATABASE_URL}
      - STRIPE_SECRET_KEY=\${STRIPE_SECRET_KEY}
    restart: unless-stopped

# In CI (no .env file written):
# nexora run --env ${envSlug} -- docker compose -f deploy/docker-compose.${envSlug}.yml up -d`,
    },
    {
      id: "kubernetes",
      name: "Kubernetes",
      icon: Boxes,
      summary: `Synchronize a Kubernetes Secret from ${projectName} → ${envName} using a dedicated CronJob or CI deploy step.`,
      steps: [
        "Build an internal image containing nexora and kubectl (for example your-registry/nexora-cli).",
        `Store a read-only token bound to ${projectName} → ${envName} in a Kubernetes Secret named nexora-ci.`,
        "Grant the job's ServiceAccount only get/patch on the target Secret.",
        "nexora pull writes .env with mode 0600; kubectl consumes it with --from-env-file and nothing is printed.",
      ],
      filename: "deploy/nexora-secret-sync.yaml",
      code: `apiVersion: batch/v1
kind: CronJob
metadata:
  name: nexora-secret-sync
spec:
  schedule: "*/15 * * * *"
  jobTemplate:
    spec:
      template:
        spec:
          restartPolicy: OnFailure
          containers:
            - name: sync
              image: your-registry/nexora-cli:latest  # nexora + kubectl
              env:
                - name: NEXORA_API_URL
                  value: ${origin}
                - name: NEXORA_TOKEN
                  valueFrom:
                    secretKeyRef: { name: nexora-ci, key: token }
              command: ["/bin/sh", "-c"]
              args:
                - |
                  set -eu
                  nexora init --project ${projectSlug} --env ${envSlug} --no-gitignore
                  nexora pull
                  kubectl create secret generic app-config \\
                    --from-env-file=.env --dry-run=client -o yaml | kubectl apply -f -`,
    },
    {
      id: "argocd",
      name: "Argo CD",
      icon: Layers,
      summary: `Use an Argo CD PreSync hook Job so the Kubernetes Secret for ${projectName} → ${envName} is refreshed before workloads roll out.`,
      steps: [
        "Package nexora + kubectl in an internal image and store the token in the nexora-ci Secret.",
        `Add the PreSync Job alongside the application manifests for ${projectName}.`,
        "Scope the Job's ServiceAccount to the single application Secret.",
      ],
      filename: "deploy/argocd-nexora-presync.yaml",
      code: `apiVersion: batch/v1
kind: Job
metadata:
  name: nexora-config-sync
  annotations:
    argocd.argoproj.io/hook: PreSync
    argocd.argoproj.io/hook-delete-policy: BeforeHookCreation
spec:
  backoffLimit: 2
  template:
    spec:
      restartPolicy: Never
      containers:
        - name: sync
          image: your-registry/nexora-cli:latest
          env:
            - name: NEXORA_API_URL
              value: ${origin}
            - name: NEXORA_TOKEN
              valueFrom:
                secretKeyRef: { name: nexora-ci, key: token }
          command: ["/bin/sh", "-c"]
          args:
            - |
              set -eu
              nexora init --project ${projectSlug} --env ${envSlug} --no-gitignore
              nexora pull
              kubectl create secret generic app-config \\
                --from-env-file=.env --dry-run=client -o yaml | kubectl apply -f -`,
    },
  ];
}

function CreateWebhookDialog({
  open,
  onOpenChange,
  orgId,
  availableEvents,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  orgId: string;
  availableEvents: string[];
  onCreated: (created: { webhook: WebhookView; signingSecret: string }) => void;
}) {
  const queryClient = useQueryClient();
  const [name, setName] = React.useState("");
  const [url, setUrl] = React.useState("");
  const [events, setEvents] = React.useState<string[]>([]);
  const [submitting, setSubmitting] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setName("");
      setUrl("");
      setEvents(availableEvents.length > 0 ? [availableEvents[0]!] : []);
    }
  }, [open, availableEvents]);

  function toggleEvent(event: string, checked: boolean) {
    setEvents((prev) => (checked ? Array.from(new Set([...prev, event])) : prev.filter((e) => e !== event)));
  }

  async function submit(e: React.FormEvent) {
    e.preventDefault();
    if (!name.trim() || !url.trim()) {
      toast.error("Enter a name and endpoint URL");
      return;
    }
    if (events.length === 0) {
      toast.error("Select at least one event");
      return;
    }
    setSubmitting(true);
    try {
      const created = await apiFetch<{ webhook: WebhookView; signingSecret: string }>("/webhooks", {
        method: "POST",
        body: { organizationId: orgId, name: name.trim(), url: url.trim(), events },
      });
      await queryClient.invalidateQueries({ queryKey: ["webhooks", orgId] });
      onCreated(created);
      onOpenChange(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setSubmitting(false);
    }
  }

  const eventHelp: Record<string, string> = {
    "environment.updated": "Variables added, updated, deleted, rotated, imported, copied, rolled back, or pushed via CLI. Payload includes keys/counts, never values.",
    "secret.revealed": "A secret was revealed or exported with secrets. Payload includes the key name and actor, never the value.",
    "variables.imported": "A bulk import completed. Includes format, mode, and counts.",
  };

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>Add webhook</DialogTitle>
          <DialogDescription>Nexora POSTs a JSON event with an HMAC-SHA256 signature to your endpoint after the triggering transaction commits. Payloads never contain secret values.</DialogDescription>
        </DialogHeader>
        <form onSubmit={submit} className="space-y-4">
          <div className="space-y-1.5">
            <Label htmlFor="webhook-name">Name</Label>
            <Input id="webhook-name" placeholder="Webhook name" autoFocus value={name} onChange={(e) => setName(e.target.value)} maxLength={100} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="webhook-url">Endpoint URL</Label>
            <Input id="webhook-url" placeholder="https://your-endpoint/hook" value={url} onChange={(e) => setUrl(e.target.value)} className="font-mono text-[12.5px]" maxLength={1000} />
            <p className="text-[11px] text-muted-foreground">HTTPS is required in production. Private and loopback targets are blocked unless the operator enables local development delivery.</p>
          </div>
          <div className="space-y-2">
            <Label>Events</Label>
            <div className="space-y-2">
              {availableEvents.map((event) => (
                <label key={event} className={cn("flex cursor-pointer items-start gap-2.5 rounded-lg border p-3 transition-colors", events.includes(event) ? "border-primary/40 bg-primary/[0.04]" : "hover:bg-accent/40")}>
                  <Checkbox checked={events.includes(event)} onCheckedChange={(checked) => toggleEvent(event, checked === true)} className="mt-0.5" aria-label={event} />
                  <span>
                    <span className="block font-mono text-xs font-medium">{event}</span>
                    <span className="mt-1 block text-[11px] leading-relaxed text-muted-foreground">{eventHelp[event]}</span>
                  </span>
                </label>
              ))}
            </div>
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={submitting}><WebhookIcon /> Add webhook</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

function DeliveriesDialog({ webhook, onOpenChange }: { webhook: WebhookView | null; onOpenChange: (open: boolean) => void }) {
  const query = useQuery<{ items: WebhookDelivery[]; total: number; totalPages: number }>({
    queryKey: ["webhook-deliveries", webhook?.id],
    queryFn: () => apiFetch(`/webhooks/${webhook?.id}/deliveries?page=0&size=25`),
    enabled: !!webhook,
    refetchInterval: webhook ? 5000 : false,
  });
  return (
    <Dialog open={!!webhook} onOpenChange={onOpenChange}>
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle>Webhook deliveries</DialogTitle>
          <DialogDescription>Recent delivery attempts for {webhook?.name}. Failed deliveries retry up to three times with a short backoff; failures notify organization admins.</DialogDescription>
        </DialogHeader>
        {query.isLoading ? (
          <div className="space-y-2">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
        ) : query.isError ? (
          <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        ) : !query.data || query.data.items.length === 0 ? (
          <EmptyState icon={<Send className="h-5 w-5" />} title="No deliveries yet" description="Use Send test or trigger an event to see delivery attempts here." />
        ) : (
          <div className="divide-y rounded-lg border">
            {query.data.items.map((delivery) => (
              <div key={delivery.id} className="flex flex-wrap items-center gap-3 px-3.5 py-3 text-xs">
                <Badge variant={delivery.status === "SUCCESS" ? "success" : delivery.status === "FAILED" ? "danger" : "warning"}>{delivery.status}</Badge>
                <span className="font-mono font-medium">{delivery.event}</span>
                <span className="text-muted-foreground">attempts {delivery.attempts}{delivery.responseStatus ? ` · HTTP ${delivery.responseStatus}` : ""}</span>
                <span className="ml-auto text-muted-foreground" title={formatDate(delivery.createdAt)}>{formatRelative(delivery.createdAt)}</span>
                {delivery.errorMessage ? <p className="w-full text-[11px] text-destructive">{delivery.errorMessage}</p> : null}
              </div>
            ))}
          </div>
        )}
        <DialogFooter>
          <Button variant="outline" onClick={() => void query.refetch()} disabled={query.isFetching}><RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh</Button>
          <Button onClick={() => onOpenChange(false)}>Close</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}

export default function IntegrationsPage() {
  const activeOrg = useActiveOrg();
  const queryClient = useQueryClient();
  const isAdmin = canManageOrg(activeOrg.role);
  const [providerId, setProviderId] = React.useState("github");
  const [origin, setOrigin] = React.useState<string | null>(null);
  const [projectId, setProjectId] = React.useState("");
  const [envId, setEnvId] = React.useState("");
  const [createOpen, setCreateOpen] = React.useState(false);
  const [createdSecret, setCreatedSecret] = React.useState<{ webhook: WebhookView; signingSecret: string } | null>(null);
  const [deliveriesFor, setDeliveriesFor] = React.useState<WebhookView | null>(null);
  const [deleting, setDeleting] = React.useState<WebhookView | null>(null);
  const [busyId, setBusyId] = React.useState<string | null>(null);

  React.useEffect(() => {
    setOrigin(window.location.origin);
  }, []);

  const projectsQuery = useQuery<ProjectPage>({
    queryKey: ["projects", activeOrg.id, "integrations"],
    queryFn: () => {
      const params = new URLSearchParams({ page: "0", size: "48" });
      return apiFetch<ProjectPage>(`/organizations/${activeOrg.id}/projects?${params.toString()}`);
    },
  });

  const webhooksQuery = useQuery<WebhookList>({
    queryKey: ["webhooks", activeOrg.id],
    queryFn: () => apiFetch<WebhookList>(`/webhooks?orgId=${activeOrg.id}`),
    enabled: isAdmin,
  });

  const projects = projectsQuery.data?.items ?? [];
  const selectedProject = projects.find((item) => item.id === projectId) ?? projects[0] ?? null;
  const projectDetailQuery = useQuery<ProjectDetail>({
    queryKey: ["project", selectedProject?.id],
    queryFn: () => apiFetch<ProjectDetail>(`/projects/${selectedProject!.id}`),
    enabled: !!selectedProject,
  });
  const environments = projectDetailQuery.data?.environments ?? [];
  const selectedEnv =
    environments.find((item) => item.id === envId) ??
    environments.find((item) => item.slug === "production") ??
    environments[0] ??
    null;
  const ciProviders =
    origin && selectedProject && selectedEnv
      ? buildCiProviders({
          projectName: selectedProject.name,
          projectSlug: selectedProject.slug,
          envName: selectedEnv.name,
          envSlug: selectedEnv.slug,
          origin,
        })
      : [];
  const provider = ciProviders.find((item) => item.id === providerId) ?? ciProviders[0] ?? null;

  async function toggleEnabled(webhook: WebhookView, enabled: boolean) {
    setBusyId(webhook.id);
    try {
      await apiFetch<WebhookView>(`/webhooks/${webhook.id}`, { method: "PATCH", body: { enabled } });
      await queryClient.invalidateQueries({ queryKey: ["webhooks", activeOrg.id] });
      toast.success(enabled ? `${webhook.name} enabled` : `${webhook.name} disabled`);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  async function testWebhook(webhook: WebhookView) {
    setBusyId(webhook.id);
    try {
      await apiFetch<{ deliveryId: string }>(`/webhooks/${webhook.id}/test`, { method: "POST" });
      toast.success("Test webhook queued — delivery happens asynchronously");
      window.setTimeout(() => {
        void queryClient.invalidateQueries({ queryKey: ["webhooks", activeOrg.id] });
        void queryClient.invalidateQueries({ queryKey: ["webhook-deliveries", webhook.id] });
      }, 1200);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  async function deleteWebhook() {
    if (!deleting) return;
    setBusyId(deleting.id);
    try {
      await apiFetch<void>(`/webhooks/${deleting.id}`, { method: "DELETE" });
      await queryClient.invalidateQueries({ queryKey: ["webhooks", activeOrg.id] });
      toast.success(`${deleting.name} deleted`);
      setDeleting(null);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  const webhooks = webhooksQuery.data?.items ?? [];

  return (
    <div>
      <PageHeader
        title="Integrations"
        description="Connect Nexora to your delivery pipelines and external systems. Everything uses short-lived scoped tokens and signed events — no permanent credentials in logs or manifests."
      />

      <Tabs defaultValue="ci">
        <TabsList>
          <TabsTrigger value="ci"><Terminal /> CI/CD pipelines</TabsTrigger>
          <TabsTrigger value="webhooks"><WebhookIcon /> Webhooks</TabsTrigger>
        </TabsList>

        <TabsContent value="ci" className="space-y-4">
          {!origin || projectsQuery.isLoading || (selectedProject && projectDetailQuery.isLoading) ? (
            <div className="space-y-4" aria-label="Loading CI/CD recipes">
              <div className="flex gap-3">
                <Skeleton className="h-9 w-64 rounded-md" />
                <Skeleton className="h-9 w-56 rounded-md" />
              </div>
              <Skeleton className="h-10 w-full max-w-xl rounded-md" />
              <div className="grid gap-4 lg:grid-cols-[0.78fr_1.22fr]">
                <Skeleton className="h-72 rounded-lg" />
                <Skeleton className="h-72 rounded-lg" />
              </div>
            </div>
          ) : projectsQuery.isError ? (
            <ErrorState
              title="Could not load projects"
              message={errorMessage(projectsQuery.error)}
              onRetry={() => void projectsQuery.refetch()}
            />
          ) : !selectedProject ? (
            <EmptyState
              icon={<Terminal className="h-4 w-4" />}
              title="Create a project to generate CI/CD snippets"
              description="Pipeline recipes are built from your real project and environment names. Create your first project to get started."
              action={
                <CreateProjectDialog
                  trigger={
                    <Button>
                      <Plus /> New project
                    </Button>
                  }
                />
              }
            />
          ) : projectDetailQuery.isError ? (
            <ErrorState
              title="Could not load project environments"
              message={errorMessage(projectDetailQuery.error)}
              onRetry={() => void projectDetailQuery.refetch()}
            />
          ) : !selectedEnv || !provider ? (
            <EmptyState
              icon={<Terminal className="h-4 w-4" />}
              title="No environment available"
              description="The selected project has no environments you can access. Create an environment from the project page first."
            />
          ) : (
            <>
              <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
                <div className="w-full space-y-1.5 sm:w-64">
                  <label htmlFor="integration-project" className="text-xs font-medium text-muted-foreground">Project</label>
                  <Select
                    id="integration-project"
                    value={selectedProject.id}
                    onChange={(event) => {
                      setProjectId(event.target.value);
                      setEnvId("");
                    }}
                    options={projects.map((item) => ({ value: item.id, label: item.name }))}
                  />
                </div>
                <div className="w-full space-y-1.5 sm:w-60">
                  <label htmlFor="integration-environment" className="text-xs font-medium text-muted-foreground">Environment</label>
                  <Select
                    id="integration-environment"
                    value={selectedEnv.id}
                    onChange={(event) => setEnvId(event.target.value)}
                    options={environments.map((item) => ({ value: item.id, label: `${item.name} (${item.slug})` }))}
                  />
                </div>
                <p className="pb-2 text-[11px] text-muted-foreground">Snippets use this real project, environment, and origin.</p>
              </div>

              <div className="no-scrollbar flex gap-1.5 overflow-x-auto pb-1" role="tablist" aria-label="CI/CD providers">
                {ciProviders.map((p) => {
                  const Icon = p.icon;
                  return (
                    <button
                      key={p.id}
                      type="button"
                      role="tab"
                      aria-selected={provider.id === p.id}
                      onClick={() => setProviderId(p.id)}
                      className={cn(
                        "inline-flex shrink-0 items-center gap-2 rounded-md border px-3 py-1.5 text-xs font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                        provider.id === p.id ? "border-primary/40 bg-primary/10 text-foreground" : "bg-card text-muted-foreground hover:bg-accent hover:text-foreground",
                      )}
                    >
                      <Icon className={cn("h-3.5 w-3.5", provider.id === p.id ? "text-primary" : "")} /> {p.name}
                    </button>
                  );
                })}
              </div>

              <div className="grid gap-4 lg:grid-cols-[0.78fr_1.22fr]">
                <div className="space-y-4">
                  <Card>
                    <CardHeader>
                      <div className="flex items-center gap-2.5">
                        <span className="flex h-8 w-8 items-center justify-center rounded-md border border-border bg-muted/50 text-muted-foreground"><provider.icon className="h-4 w-4" /></span>
                        <div>
                          <CardTitle className="text-[15px]">{provider.name}</CardTitle>
                          <CardDescription className="text-xs">Recipe · {provider.filename}</CardDescription>
                        </div>
                      </div>
                    </CardHeader>
                    <CardContent className="space-y-3">
                      <p className="text-[13px] leading-relaxed text-muted-foreground">{provider.summary}</p>
                      <ol className="space-y-2.5">
                        {provider.steps.map((step, index) => (
                          <li key={index} className="flex gap-2.5 text-xs leading-relaxed">
                            <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded bg-muted text-[10px] font-semibold text-muted-foreground">{index + 1}</span>
                            <span>{step}</span>
                          </li>
                        ))}
                      </ol>
                    </CardContent>
                  </Card>
                  <Card className="bg-muted/30">
                    <CardContent className="p-4">
                      <div className="mb-1.5 flex items-center gap-2 text-xs font-semibold"><Check className="h-3.5 w-3.5 text-success" /> Security rules for pipelines</div>
                      <ul className="space-y-1.5 text-[11.5px] leading-relaxed text-muted-foreground">
                        <li>• Use <span className="font-medium text-foreground">sync:read</span> tokens bound to a single environment for deployments.</li>
                        <li>• Keep tokens in your CI provider&apos;s masked secret store, never in YAML or logs.</li>
                        <li>• Rotate tokens on a schedule and revoke immediately if a job is compromised.</li>
                        <li>• Never run with shell tracing enabled around <code className="font-mono">nexora run</code>.</li>
                      </ul>
                    </CardContent>
                  </Card>
                </div>

                <Card className="overflow-hidden">
                  <div className="flex items-center justify-between border-b bg-muted/30 px-4 py-2.5">
                    <span className="font-mono text-[11px] text-muted-foreground">{provider.filename}</span>
                    <CopyButton value={provider.code} variant="outline" size="sm" label="Copy snippet" toastLabel="Snippet copied" />
                  </div>
                  <pre className="max-h-[560px] overflow-auto bg-[#0b0b0e] p-4 font-mono text-[11.5px] leading-relaxed text-neutral-300">
                    <code>{provider.code}</code>
                  </pre>
                </Card>
              </div>

              <Card>
                <CardHeader>
                  <CardTitle className="text-sm">How nexora run works</CardTitle>
                  <CardDescription className="text-xs">One mechanism works across every CI provider.</CardDescription>
                </CardHeader>
                <CardContent className="grid gap-3 text-xs leading-relaxed text-muted-foreground md:grid-cols-3">
                  <div className="rounded-md border bg-background/60 p-3"><span className="mb-1 block font-medium text-foreground">1 · Authenticate</span>The CLI sends <code className="font-mono">NEXORA_TOKEN</code> as a bearer token over TLS with certificate validation. The token must carry <code className="font-mono">sync:read</code> and be bound to the environment.</div>
                  <div className="rounded-md border bg-background/60 p-3"><span className="mb-1 block font-medium text-foreground">2 · Fetch minimally</span>The CLI downloads the environment snapshot only if the ETag changed. Values are kept in memory and merged into the child process environment.</div>
                  <div className="rounded-md border bg-background/60 p-3"><span className="mb-1 block font-medium text-foreground">3 · Execute &amp; propagate</span>Your command inherits stdout/stderr and exit code. Nexora itself never prints secret values and does not write a local .env file for <code className="font-mono">run</code>.</div>
                </CardContent>
              </Card>
            </>
          )}
        </TabsContent>

        <TabsContent value="webhooks" className="space-y-4">
          {!isAdmin ? (
            <AdminRequired title="Webhooks require organization admin access" />
          ) : (
            <>
              {createdSecret ? (
                <Card className="border-primary/35 bg-primary/[0.04]">
                  <CardContent className="p-4 sm:p-5">
                    <div className="flex items-start gap-3">
                      <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary"><WebhookIcon className="h-4 w-4" /></span>
                      <div className="min-w-0 flex-1">
                        <div className="flex flex-wrap items-center gap-2">
                          <h3 className="text-sm font-semibold">Signing secret for {createdSecret.webhook.name}</h3>
                          <Badge variant="warning">Shown once</Badge>
                        </div>
                        <p className="mt-1 text-xs leading-relaxed text-muted-foreground">
                          Verify every delivery by computing HMAC-SHA256 over the raw request body with this secret and comparing it to the <code className="font-mono">X-Nexora-Signature: sha256=…</code> header in constant time. The secret is stored encrypted and cannot be shown again.
                        </p>
                        <div className="mt-3 flex flex-col gap-2 sm:flex-row sm:items-center">
                          <code className="min-w-0 flex-1 select-all break-all rounded-md border bg-background px-3 py-2 font-mono text-[11.5px]">{createdSecret.signingSecret}</code>
                          <CopyButton value={createdSecret.signingSecret} variant="default" size="default" label="Copy signing secret" toastLabel="Signing secret copied" className="shrink-0" />
                        </div>
                      </div>
                      <Button variant="ghost" size="icon-sm" onClick={() => setCreatedSecret(null)} aria-label="Dismiss signing secret"><X /></Button>
                    </div>
                  </CardContent>
                </Card>
              ) : null}

              <div className="flex flex-wrap items-center justify-between gap-3">
                <div>
                  <h2 className="text-sm font-semibold">Webhook endpoints</h2>
                  <p className="mt-0.5 text-xs text-muted-foreground">Signed HTTP POST notifications for configuration changes and secret access events. Values are never included.</p>
                </div>
                <div className="flex gap-2">
                  <Button variant="outline" size="sm" onClick={() => void webhooksQuery.refetch()} disabled={webhooksQuery.isFetching}><RefreshCw className={webhooksQuery.isFetching ? "animate-spin" : ""} /> Refresh</Button>
                  <Button size="sm" onClick={() => setCreateOpen(true)}><Plus /> Add webhook</Button>
                </div>
              </div>

              {webhooksQuery.isLoading ? (
                <div className="space-y-3">{Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-28 rounded-lg" />)}</div>
              ) : webhooksQuery.isError ? (
                <ErrorState title="Could not load webhooks" message={errorMessage(webhooksQuery.error)} onRetry={() => void webhooksQuery.refetch()} />
              ) : webhooks.length === 0 ? (
                <EmptyState
                  icon={<WebhookIcon className="h-5 w-5" />}
                  title="No webhooks configured"
                  description="Send signed events to Slack relays, audit collectors, or deployment automation when environments change or secrets are revealed."
                  action={<Button size="sm" onClick={() => setCreateOpen(true)}><Plus /> Add webhook</Button>}
                />
              ) : (
                <div className="space-y-3">
                  {webhooks.map((webhook) => (
                    <Card key={webhook.id}>
                      <CardContent className="p-4 sm:p-5">
                        <div className="flex flex-col gap-4 lg:flex-row lg:items-start lg:justify-between">
                          <div className="min-w-0 flex-1">
                            <div className="flex flex-wrap items-center gap-2">
                              <span className="flex h-8 w-8 items-center justify-center rounded-md border bg-background text-muted-foreground"><WebhookIcon className="h-3.5 w-3.5" /></span>
                              <h3 className="text-[14px] font-semibold">{webhook.name}</h3>
                              {webhook.lastDeliveryStatus ? (
                                <Badge variant={webhook.lastDeliveryStatus === "SUCCESS" ? "success" : webhook.lastDeliveryStatus === "FAILED" ? "danger" : "warning"}>
                                  Last delivery {webhook.lastDeliveryStatus.toLowerCase()}
                                </Badge>
                              ) : (
                                <Badge variant="neutral">No deliveries yet</Badge>
                              )}
                              {webhook.enabled ? <Badge variant="success">Enabled</Badge> : <Badge variant="outline">Disabled</Badge>}
                            </div>
                            <p className="mt-2 truncate font-mono text-[11.5px] text-muted-foreground" title={webhook.url}>{webhook.url}</p>
                            <div className="mt-2.5 flex flex-wrap gap-1.5">
                              {webhook.events.map((event) => <Badge key={event} variant="outline" className="font-mono text-[10px]">{event}</Badge>)}
                            </div>
                            <p className="mt-2 text-[11px] text-muted-foreground">
                              Created {formatDate(webhook.createdAt, false)}{webhook.lastDeliveryAt ? ` · Last delivery ${formatRelative(webhook.lastDeliveryAt)}` : ""}
                            </p>
                          </div>
                          <div className="flex shrink-0 flex-wrap items-center gap-2">
                            <label className="flex cursor-pointer items-center gap-2 rounded-md border px-2.5 py-1.5 text-xs text-muted-foreground">
                              <Switch checked={webhook.enabled} disabled={busyId === webhook.id} onCheckedChange={(checked) => void toggleEnabled(webhook, checked)} aria-label={`Enable ${webhook.name}`} />
                              {webhook.enabled ? "Enabled" : "Paused"}
                            </label>
                            <Button variant="outline" size="sm" onClick={() => void testWebhook(webhook)} disabled={busyId === webhook.id}><Send /> Send test</Button>
                            <Button variant="outline" size="sm" onClick={() => setDeliveriesFor(webhook)}><ExternalLink /> Deliveries</Button>
                            <Button variant="ghost" size="icon-sm" onClick={() => setDeleting(webhook)} aria-label={`Delete ${webhook.name}`} disabled={busyId === webhook.id}><Trash2 className="text-muted-foreground hover:text-destructive" /></Button>
                          </div>
                        </div>
                      </CardContent>
                    </Card>
                  ))}
                </div>
              )}

              <div className="flex items-start gap-2.5 rounded-lg border bg-muted/30 px-4 py-3 text-[11.5px] leading-relaxed text-muted-foreground">
                <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                <span>
                  Delivery is attempted asynchronously after the database transaction commits, with up to three attempts and a short backoff. Retries run in-process; failed deliveries are recorded in Deliveries and admins receive an in-app notification. Redirects are never followed.
                </span>
              </div>

              <CreateWebhookDialog
                open={createOpen}
                onOpenChange={setCreateOpen}
                orgId={activeOrg.id}
                availableEvents={webhooksQuery.data?.availableEvents ?? ["environment.updated", "secret.revealed", "variables.imported"]}
                onCreated={(result) => setCreatedSecret(result)}
              />
              <DeliveriesDialog webhook={deliveriesFor} onOpenChange={(open) => !open && setDeliveriesFor(null)} />
              <AlertDialog open={!!deleting} onOpenChange={(open) => !open && setDeleting(null)}>
                <AlertDialogContent>
                  <AlertDialogHeader>
                    <AlertDialogTitle>Delete webhook “{deleting?.name}”?</AlertDialogTitle>
                    <AlertDialogDescription>Future events will no longer be delivered to this endpoint. Delivery history for this webhook is deleted with it. This action cannot be undone.</AlertDialogDescription>
                  </AlertDialogHeader>
                  <AlertDialogFooter>
                    <AlertDialogCancel>Cancel</AlertDialogCancel>
                    <AlertDialogAction destructive disabled={busyId === deleting?.id} onClick={(e) => { e.preventDefault(); void deleteWebhook(); }}><Trash2 className="h-4 w-4" /> Delete webhook</AlertDialogAction>
                  </AlertDialogFooter>
                </AlertDialogContent>
              </AlertDialog>
            </>
          )}
        </TabsContent>
      </Tabs>
    </div>
  );
}
