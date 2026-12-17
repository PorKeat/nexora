"use client";

import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";
import { ArrowRight, Copy, TriangleAlert } from "lucide-react";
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
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import type { CopyResult } from "@/types/api";

export interface CopySource {
  id: string;
  name: string;
  secretCount: number;
  canReveal: boolean;
}

export interface CopyTarget {
  id: string;
  name: string;
  version?: number;
  canWrite: boolean;
  secretCount: number;
  canReveal: boolean;
}

export function CopyVariablesDialog({
  open,
  onOpenChange,
  source,
  targets,
  fixedTargetId,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  source: CopySource;
  targets: CopyTarget[];
  fixedTargetId?: string;
}) {
  const queryClient = useQueryClient();
  const eligibleTargets = React.useMemo(
    () => targets.filter((t) => t.id !== source.id && t.canWrite),
    [targets, source.id],
  );
  const [targetId, setTargetId] = React.useState("");
  const [targetBaseVersion, setTargetBaseVersion] = React.useState<number | undefined>(undefined);
  const [mode, setMode] = React.useState<"merge" | "replace">("merge");
  const [message, setMessage] = React.useState("");
  const [submitting, setSubmitting] = React.useState(false);
  const wasOpenRef = React.useRef(false);

  React.useEffect(() => {
    const wasOpen = wasOpenRef.current;
    wasOpenRef.current = open;
    if (!open || wasOpen) return;
    const preferred = fixedTargetId && eligibleTargets.some((t) => t.id === fixedTargetId) ? fixedTargetId : eligibleTargets[0]?.id ?? "";
    setTargetId(preferred);
    setTargetBaseVersion(eligibleTargets.find((t) => t.id === preferred)?.version);
    setMode("merge");
    setMessage("");
  }, [open, fixedTargetId, eligibleTargets]);

  const sourceReady = source.canReveal || source.secretCount === 0;
  const target = eligibleTargets.find((t) => t.id === targetId);
  const targetReady = !!target && (target.canReveal || target.secretCount === 0);
  const canSubmit = sourceReady && targetReady && !submitting;

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!canSubmit || !target) return;
    setSubmitting(true);
    try {
      const result = await apiFetch<CopyResult>(`/environments/${source.id}/copy`, {
        method: "POST",
        body: { targetEnvironmentId: target.id, mode, message: message.trim() || undefined, baseVersion: targetBaseVersion },
      });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["variables", target.id] }),
        queryClient.invalidateQueries({ queryKey: ["versions", target.id] }),
        queryClient.invalidateQueries({ queryKey: ["version-detail", target.id] }),
        queryClient.invalidateQueries({ queryKey: ["environment", target.id] }),
        queryClient.invalidateQueries({ queryKey: ["environment", source.id] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["projects"] }),
        queryClient.invalidateQueries({ queryKey: ["compare"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["access-overview"] }),
      ]);
      if (result.added + result.updated + result.deleted === 0) {
        toast.info(`${target.name} already matches ${source.name}`);
      } else {
        toast.success(`${target.name} updated to v${result.version} · +${result.added} ~${result.updated} -${result.deleted}`);
      }
      onOpenChange(false);
    } catch (error) {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(errorMessage(error));
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["variables", target.id] }),
          queryClient.invalidateQueries({ queryKey: ["environment", target.id] }),
          queryClient.invalidateQueries({ queryKey: ["versions", target.id] }),
          queryClient.invalidateQueries({ queryKey: ["version-detail", target.id] }),
          queryClient.invalidateQueries({ queryKey: ["environment", source.id] }),
        ]);
        onOpenChange(false);
        return;
      }
      toast.error(errorMessage(error));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2"><Copy className="h-4 w-4 text-primary" /> Copy variables</DialogTitle>
          <DialogDescription>
            Copy every variable from <span className="font-medium text-foreground">{source.name}</span> into another environment. Values are re-encrypted for the target environment on the server.
          </DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={submit} className="space-y-4">
          {!sourceReady ? (
            <div className="flex items-start gap-2.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-xs leading-relaxed">
              <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
              <span>
                {source.name} contains secrets and you don&apos;t have reveal access there. Copying requires reveal access in the source.
              </span>
            </div>
          ) : null}
          {sourceReady && target && !targetReady ? (
            <div className="flex items-start gap-2.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-xs leading-relaxed">
              <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
              <span>
                {target.name} contains secrets and you don&apos;t have reveal access there. Request reveal access or choose another target.
              </span>
            </div>
          ) : null}

          <div className="space-y-1.5">
            <Label htmlFor="copy-target">Target environment</Label>
            {fixedTargetId ? (
              <div className="flex h-9 items-center rounded-md border bg-muted/40 px-3 text-sm">{target?.name ?? "Unavailable target"}</div>
            ) : eligibleTargets.length === 0 ? (
              <div className="rounded-md border border-dashed px-3 py-3 text-xs text-muted-foreground">
                You need write access to another environment in this organization to copy variables.
              </div>
            ) : (
              <Select
                id="copy-target"
                value={targetId}
                onValueChange={(value) => {
                  setTargetId(value);
                  setTargetBaseVersion(eligibleTargets.find((t) => t.id === value)?.version);
                }}
                options={eligibleTargets.map((t) => ({ value: t.id, label: t.name }))}
              />
            )}
          </div>

          <div className="space-y-1.5">
            <Label>Mode</Label>
            <div className="grid gap-2 sm:grid-cols-2">
              <button
                type="button"
                onClick={() => setMode("merge")}
                className={`rounded-md border p-3 text-left transition-colors ${mode === "merge" ? "border-primary/50 bg-primary/[0.06] ring-1 ring-primary/20" : "hover:bg-accent/50"}`}
              >
                <span className="block text-xs font-semibold">Merge</span>
                <span className="mt-1 block text-[11px] leading-relaxed text-muted-foreground">Add and update matching keys. Keep target-only variables.</span>
              </button>
              <button
                type="button"
                onClick={() => setMode("replace")}
                className={`rounded-md border p-3 text-left transition-colors ${mode === "replace" ? "border-destructive/50 bg-destructive/[0.06] ring-1 ring-destructive/20" : "hover:bg-accent/50"}`}
              >
                <span className="block text-xs font-semibold">Replace</span>
                <span className="mt-1 block text-[11px] leading-relaxed text-muted-foreground">Make the target identical. Deletes target-only variables.</span>
              </button>
            </div>
            {mode === "replace" ? (
              <p className="flex items-start gap-1.5 text-[11px] leading-relaxed text-destructive">
                <TriangleAlert className="mt-0.5 h-3 w-3 shrink-0" /> Variables that exist only in {target?.name ?? "the target"} will be deleted. A new version is created so you can roll back.
              </p>
            ) : null}
          </div>

          <div className="space-y-1.5">
            <Label htmlFor="copy-message">Version message <span className="font-normal text-muted-foreground">(optional)</span></Label>
            <Input id="copy-message" placeholder={`Copied variables from ${source.name}`} maxLength={500} value={message} onChange={(e) => setMessage(e.target.value)} />
          </div>

          {source.name && target ? (
            <div className="flex items-center gap-2 rounded-md border bg-muted/30 px-3 py-2 text-xs">
              <span className="font-medium">{source.name}</span>
              <ArrowRight className="h-3.5 w-3.5 text-muted-foreground" />
              <span className="font-medium">{target.name}</span>
              <span className="ml-auto text-muted-foreground">{mode === "merge" ? "Merge" : "Replace all"}</span>
            </div>
          ) : null}

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={submitting} disabled={!canSubmit} variant={mode === "replace" ? "destructive" : "default"}>
              <Copy /> Copy variables
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
