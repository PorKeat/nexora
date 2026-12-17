"use client";

import * as React from "react";
import { useQueryClient } from "@tanstack/react-query";
import { FileUp, TriangleAlert, Upload } from "lucide-react";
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
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { Input, Textarea } from "@/components/ui/input";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { bytesLabel, cn } from "@/lib/utils";
import type { ConfigFormat, ImportResult } from "@/types/api";

const MAX_BYTES = 1024 * 1024;

export function ImportVariablesDialog({
  environmentId,
  environmentName,
  baseVersion,
  open,
  onOpenChange,
}: {
  environmentId: string;
  environmentName: string;
  baseVersion?: number;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const queryClient = useQueryClient();
  const [format, setFormat] = React.useState<ConfigFormat>("env");
  const [content, setContent] = React.useState("");
  const [mode, setMode] = React.useState<"merge" | "replace">("merge");
  const [secretMode, setSecretMode] = React.useState<"auto" | "all" | "none">("auto");
  const [message, setMessage] = React.useState("");
  const [submitting, setSubmitting] = React.useState(false);
  const [fileName, setFileName] = React.useState<string | null>(null);
  const [dragActive, setDragActive] = React.useState(false);
  const fileRef = React.useRef<HTMLInputElement>(null);
  const size = new Blob([content]).size;
  const tooLarge = size > MAX_BYTES;

  React.useEffect(() => {
    if (open) {
      setFormat("env");
      setContent("");
      setMode("merge");
      setSecretMode("auto");
      setMessage("");
      setFileName(null);
      setDragActive(false);
    }
  }, [open]);

  async function readFile(file: File) {
    if (file.size > MAX_BYTES) {
      toast.error("File is larger than the 1 MB import limit");
      return;
    }
    const text = await file.text();
    setContent(text);
    setFileName(file.name);
    const lower = file.name.toLowerCase();
    if (lower.endsWith(".json")) setFormat("json");
    else if (lower.endsWith(".yaml") || lower.endsWith(".yml")) setFormat("yaml");
    else setFormat("env");
  }

  function handleDrop(event: React.DragEvent<HTMLDivElement>) {
    event.preventDefault();
    setDragActive(false);
    const file = event.dataTransfer.files?.[0];
    if (file) void readFile(file);
  }

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!content.trim()) {
      toast.error("Paste or choose a file to import");
      return;
    }
    if (tooLarge) {
      toast.error("Import content exceeds the 1 MB limit");
      return;
    }
    setSubmitting(true);
    try {
      const result = await apiFetch<ImportResult>(`/environments/${environmentId}/variables/import`, {
        method: "POST",
        body: { format, content, mode, secretMode, message: message.trim() || undefined, baseVersion },
      });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["variables", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["environment", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["versions", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["version-detail", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["projects"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["compare"] }),
      ]);
      if (result.added + result.updated + result.deleted === 0) {
        toast.info("No changes — the environment already matches this file");
      } else {
        toast.success(`Imported into ${environmentName}: +${result.added} added, ~${result.updated} updated, -${result.deleted} removed · v${result.version}`);
      }
      onOpenChange(false);
    } catch (error) {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(errorMessage(error));
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["variables", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["environment", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["versions", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["version-detail", environmentId] }),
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
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2"><Upload className="h-4 w-4 text-primary" /> Import variables</DialogTitle>
          <DialogDescription>
            Import a .env, JSON, or YAML file into <span className="font-medium text-foreground">{environmentName}</span>. Parsing and duplicate detection happen before anything is saved; the import creates one new version.
          </DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={submit} className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-3">
            <div className="space-y-1.5">
              <Label htmlFor="import-format">Format</Label>
              <Select
                id="import-format"
                value={format}
                onValueChange={(value) => setFormat(value as ConfigFormat)}
                options={[
                  { value: "env", label: ".env / dotenv" },
                  { value: "json", label: "JSON object" },
                  { value: "yaml", label: "YAML mapping" },
                ]}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="import-mode">Mode</Label>
              <Select
                id="import-mode"
                value={mode}
                onValueChange={(value) => setMode(value as "merge" | "replace")}
                options={[
                  { value: "merge", label: "Merge — add & update" },
                  { value: "replace", label: "Replace — remove missing" },
                ]}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="import-secret-mode">New keys are secret</Label>
              <Select
                id="import-secret-mode"
                value={secretMode}
                onValueChange={(value) => setSecretMode(value as "auto" | "all" | "none")}
                options={[
                  { value: "auto", label: "Auto-detect sensitive names" },
                  { value: "all", label: "Always secret" },
                  { value: "none", label: "Never secret" },
                ]}
              />
            </div>
          </div>

          <div className="space-y-1.5">
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-baseline gap-2">
                <Label htmlFor="import-content">File content</Label>
                <span className="hidden text-[11px] text-muted-foreground sm:inline">Paste, drop a file, or choose one</span>
              </div>
              <div className="flex items-center gap-2">
                {fileName ? <span className="max-w-[180px] truncate text-[11px] text-primary">{fileName}</span> : null}
                <input
                  ref={fileRef}
                  type="file"
                  className="sr-only"
                  accept=".env,.txt,.json,.yaml,.yml,text/plain,application/json,application/yaml"
                  onChange={(e) => { const file = e.target.files?.[0]; if (file) void readFile(file); e.target.value = ""; }}
                />
                <Button type="button" variant="outline" size="sm" onClick={() => fileRef.current?.click()}>
                  <FileUp /> Choose file
                </Button>
              </div>
            </div>
            <div
              className="relative"
              onDragEnter={(e) => { e.preventDefault(); setDragActive(true); }}
              onDragOver={(e) => { e.preventDefault(); if (e.dataTransfer) e.dataTransfer.dropEffect = "copy"; }}
              onDragLeave={(e) => { if (!e.currentTarget.contains(e.relatedTarget as Node | null)) setDragActive(false); }}
              onDrop={handleDrop}
            >
              <Textarea
                id="import-content"
                rows={10}
                spellCheck={false}
                className={cn("font-mono text-[12.5px] leading-relaxed transition-colors", dragActive && "border-primary ring-2 ring-primary/25")}
                placeholder={format === "env" ? '# Paste .env content or drop a .env file here\nKEY=value' : format === "json" ? '{\n  "KEY": "value"\n}' : "KEY: value"}
                value={content}
                onChange={(e) => setContent(e.target.value)}
              />
              {dragActive ? (
                <div className="pointer-events-none absolute inset-0 flex flex-col items-center justify-center gap-1.5 rounded-md border-2 border-dashed border-primary bg-background/90 text-primary">
                  <FileUp className="h-5 w-5" />
                  <span className="text-xs font-medium">Drop file to load its content</span>
                </div>
              ) : null}
            </div>
            <div className="flex items-center justify-between gap-2 text-[11px] text-muted-foreground">
              <span>Existing variables keep their secret classification and metadata; only their values are updated.</span>
              <span className={tooLarge ? "shrink-0 font-medium text-destructive" : "shrink-0"}>{bytesLabel(size)} / 1.0 MB</span>
            </div>
          </div>

          {mode === "replace" ? (
            <div className="flex items-start gap-2.5 rounded-md border border-destructive/30 bg-destructive/[0.06] px-3 py-2.5 text-xs leading-relaxed">
              <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-destructive" />
              <span>Replace mode deletes every variable that is not present in this import. A new version is created so the change can be rolled back.</span>
            </div>
          ) : null}

          <div className="space-y-1.5">
            <Label htmlFor="import-message">Version message <span className="font-normal text-muted-foreground">(optional)</span></Label>
            <Input id="import-message" placeholder="Imported from local .env" maxLength={500} value={message} onChange={(e) => setMessage(e.target.value)} />
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={submitting} disabled={!content.trim() || tooLarge} variant={mode === "replace" ? "destructive" : "default"}>
              <Upload /> Import variables
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
