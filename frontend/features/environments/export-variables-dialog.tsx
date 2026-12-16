"use client";

import * as React from "react";
import { Download, Eye, FileDown, Lock, TriangleAlert } from "lucide-react";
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
import { Switch } from "@/components/ui/switch";
import { apiDownload, errorMessage } from "@/lib/api";
import type { ConfigFormat } from "@/types/api";

export function ExportVariablesDialog({
  environmentId,
  environmentName,
  canReveal,
  open,
  onOpenChange,
}: {
  environmentId: string;
  environmentName: string;
  canReveal: boolean;
  open: boolean;
  onOpenChange: (open: boolean) => void;
}) {
  const [format, setFormat] = React.useState<ConfigFormat>("env");
  const [includeSecrets, setIncludeSecrets] = React.useState(false);
  const [busy, setBusy] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setFormat("env");
      setIncludeSecrets(false);
    }
  }, [open]);

  async function download() {
    setBusy(true);
    try {
      const { blob, filename } = await apiDownload(
        `/environments/${environmentId}/variables/export?format=${format}&includeSecrets=${includeSecrets ? "true" : "false"}`,
      );
      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");
      anchor.href = url;
      anchor.download = filename;
      document.body.appendChild(anchor);
      anchor.click();
      anchor.remove();
      URL.revokeObjectURL(url);
      toast.success(includeSecrets ? "Export downloaded with decrypted secrets. The export was audited." : "Export downloaded with secret values left blank.");
      if (includeSecrets) {
        // The UI never displays exported values; reset the sensitive option after use.
        setIncludeSecrets(false);
      }
      onOpenChange(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2"><FileDown className="h-4 w-4 text-primary" /> Export variables</DialogTitle>
          <DialogDescription>
            Download the current variables of <span className="font-medium text-foreground">{environmentName}</span> as a configuration file.
          </DialogDescription>
        </DialogHeader>
        <div className="space-y-4">
          <div className="space-y-1.5">
            <Label htmlFor="export-format">Format</Label>
            <Select
              id="export-format"
              value={format}
              onValueChange={(value) => setFormat(value as ConfigFormat)}
              options={[
                { value: "env", label: ".env — printable environment file" },
                { value: "json", label: "JSON — flat object" },
                { value: "yaml", label: "YAML — flat mapping" },
              ]}
            />
          </div>

          <div className="flex items-start justify-between gap-4 rounded-lg border bg-muted/30 p-3.5">
            <div className="flex items-start gap-2.5">
              {includeSecrets ? <Eye className="mt-0.5 h-4 w-4 shrink-0 text-primary" /> : <Lock className="mt-0.5 h-4 w-4 shrink-0 text-muted-foreground" />}
              <div>
                <Label htmlFor="export-secrets" className="text-[13px]">Include decrypted secret values</Label>
                <p className="mt-1 text-[11px] leading-relaxed text-muted-foreground">
                  {includeSecrets
                    ? "Secrets will be written in plaintext to the downloaded file. This action is audited and admins are notified."
                    : "Secret keys are included with empty values — safe for sharing as a .env.example template."}
                </p>
              </div>
            </div>
            <Switch
              id="export-secrets"
              checked={includeSecrets}
              disabled={!canReveal}
              onCheckedChange={setIncludeSecrets}
              aria-label="Include decrypted secret values"
            />
          </div>
          {!canReveal ? (
            <p className="text-[11px] leading-relaxed text-muted-foreground">
              You don&apos;t have permission to reveal secrets in this environment, so exports always omit secret values.
            </p>
          ) : null}
          {includeSecrets ? (
            <div className="flex items-start gap-2.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2.5 text-xs leading-relaxed">
              <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
              <span>Treat the downloaded file as sensitive. Delete it when finished and never commit it to version control.</span>
            </div>
          ) : null}
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
          <Button type="button" loading={busy} onClick={() => void download()} variant={includeSecrets ? "destructive" : "default"}>
            <Download /> {includeSecrets ? "Export with secrets" : "Export file"}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
