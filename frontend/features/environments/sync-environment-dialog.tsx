"use client";

import * as React from "react";
import Link from "next/link";
import { ArrowUpRight, GitCompareArrows, KeyRound, ShieldCheck, Terminal } from "lucide-react";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";

function CommandBlock({
  step,
  title,
  description,
  code,
}: {
  step: number;
  title: string;
  description: string;
  code: string;
}) {
  return (
    <div className="rounded-xl border border-border/70 bg-gradient-to-br from-muted/35 via-background/40 to-background/20 p-3.5">
      <div className="flex items-start gap-3">
        <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md border border-primary/25 bg-primary/10 text-[11px] font-semibold text-primary">{step}</span>
        <div className="min-w-0 flex-1">
          <div className="text-[12.5px] font-medium">{title}</div>
          <p className="mt-0.5 text-[11px] leading-relaxed text-muted-foreground">{description}</p>
          <div className="relative mt-2.5 overflow-hidden rounded-lg border border-border/70 bg-[#0b0b0e]">
            <pre className="overflow-x-auto p-3 pr-11 font-mono text-[11.5px] leading-relaxed text-neutral-300"><code>{code}</code></pre>
            <CopyButton value={code} variant="outline" size="icon-sm" label="Copy command" toastLabel="Command copied" className="absolute right-2 top-2 border-neutral-700 bg-neutral-900 text-neutral-300 hover:bg-neutral-800 hover:text-white" />
          </div>
        </div>
      </div>
    </div>
  );
}

export function SyncEnvironmentDialog({
  open,
  onOpenChange,
  projectId,
  projectName,
  projectSlug,
  environmentId,
  environmentName,
  environmentSlug,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  projectId: string;
  projectName: string;
  projectSlug: string;
  environmentId: string;
  environmentName: string;
  environmentSlug: string;
}) {
  const [origin, setOrigin] = React.useState("");

  React.useEffect(() => {
    if (open) setOrigin(window.location.origin);
  }, [open]);

  const apiUrl = origin || "http://localhost:3000";
  const authCode = `export NEXORA_API_URL="${apiUrl}"\nnexora login`;
  const initCode = `nexora init --project ${projectSlug} --env ${environmentSlug}`;
  const syncCode = `nexora status\nnexora pull\nnexora push`;

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <span className="flex h-7 w-7 items-center justify-center rounded-lg border border-primary/25 bg-primary/10 text-primary"><Terminal className="h-3.5 w-3.5" /></span>
            Sync {environmentName} with the CLI
          </DialogTitle>
          <DialogDescription>
            Keep local <code className="font-mono text-[11px]">.env</code> files and CI pipelines in sync with <span className="font-medium text-foreground">{projectName}</span> → <span className="font-medium text-foreground">{environmentName}</span>. Commands already use your real project and environment slugs.
          </DialogDescription>
        </DialogHeader>

        <div className="space-y-2.5">
          <CommandBlock
            step={1}
            title="Connect the CLI"
            description="Point the Nexora CLI at this workspace and sign in as yourself (or paste a scoped token when logging in from CI)."
            code={authCode}
          />
          <CommandBlock
            step={2}
            title="Link this folder to the environment"
            description="Run this once inside your repository. It records the project and environment in .nexora.json."
            code={initCode}
          />
          <CommandBlock
            step={3}
            title="Pull and push changes"
            description="Pull writes changed values locally; push plans changes first and stops on a version conflict instead of overwriting."
            code={syncCode}
          />
        </div>

        <div className="flex items-start gap-2.5 rounded-xl border border-border/70 bg-muted/25 px-3.5 py-3 text-[11px] leading-relaxed text-muted-foreground">
          <ShieldCheck className="mt-0.5 h-3.5 w-3.5 shrink-0 text-primary" />
          <span>
            Pulls use ETag / 304 so unchanged environments are skipped, and push sends a hash-only plan before uploading values. Using CI or social-only sign-in?{" "}
            <Link href="/app/tokens" className="font-medium text-foreground underline-offset-2 hover:underline">Create a scoped API token</Link>{" "}
            or grab a ready-made recipe on{" "}
            <Link href="/app/integrations" className="font-medium text-foreground underline-offset-2 hover:underline">Integrations</Link>.
          </span>
        </div>

        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>Close</Button>
          <Button asChild variant="outline">
            <Link href={`/app/projects/${projectId}/compare?base=${environmentId}`}><GitCompareArrows /> Compare environments</Link>
          </Button>
          <Button asChild>
            <Link href={`/app/projects/${projectId}/environments/${environmentId}`}><KeyRound /> Open full environment <ArrowUpRight /></Link>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
