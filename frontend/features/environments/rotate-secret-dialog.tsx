"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { Dices, RotateCw } from "lucide-react";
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
import { DateTimePicker } from "@/components/ui/date-time-picker";
import { Input, Textarea } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { fromDateTimeLocal, toDateTimeLocal } from "@/lib/utils";
import type { VariableView } from "@/types/api";

const schema = z.object({
  value: z.string().min(1, "Enter the new secret value"),
  expiresAt: z.string(),
  message: z.string().trim().max(500, "Use 500 characters or fewer"),
});
type FormValues = z.infer<typeof schema>;

function randomSecret(): string {
  const bytes = new Uint8Array(32);
  window.crypto.getRandomValues(bytes);
  let binary = "";
  bytes.forEach((b) => { binary += String.fromCharCode(b); });
  return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function RotateSecretDialog({
  environmentId,
  variable,
  baseVersion,
  onOpenChange,
}: {
  environmentId: string;
  variable: VariableView | null;
  baseVersion?: number;
  onOpenChange: (open: boolean) => void;
}) {
  const open = !!variable;
  const queryClient = useQueryClient();
  const {
    register,
    handleSubmit,
    reset,
    watch,
    setValue,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { value: "", expiresAt: "", message: "" } });

  React.useEffect(() => {
    if (variable) {
      reset({ value: "", expiresAt: toDateTimeLocal(variable.expiresAt), message: "" });
    }
  }, [variable, reset]);

  async function onSubmit(values: FormValues) {
    if (!variable) return;
    const expiresIso = fromDateTimeLocal(values.expiresAt);
    const body: Record<string, unknown> = { value: values.value, message: values.message || undefined };
    if (baseVersion !== undefined) body.baseVersion = baseVersion;
    if (expiresIso) body.expiresAt = expiresIso;
    else if (variable.expiresAt) body.clearExpiry = true;
    try {
      await apiFetch<VariableView>(`/environments/${environmentId}/variables/${variable.id}/rotate`, { method: "POST", body });
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: ["variables", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["environment", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["versions", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["version-detail", environmentId] }),
        queryClient.invalidateQueries({ queryKey: ["variable-history", environmentId, variable.id] }),
        queryClient.invalidateQueries({ queryKey: ["project"] }),
        queryClient.invalidateQueries({ queryKey: ["dashboard"] }),
        queryClient.invalidateQueries({ queryKey: ["compare"] }),
      ]);
      toast.success(`${variable.key} rotated. A new version was recorded.`);
      onOpenChange(false);
    } catch (error) {
      if (error instanceof ApiError && error.code === "VERSION_CONFLICT") {
        toast.error(errorMessage(error));
        await Promise.all([
          queryClient.invalidateQueries({ queryKey: ["variables", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["environment", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["versions", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["version-detail", environmentId] }),
          queryClient.invalidateQueries({ queryKey: ["variable-history", environmentId, variable.id] }),
        ]);
        onOpenChange(false);
        return;
      }
      toast.error(errorMessage(error));
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2"><RotateCw className="h-4 w-4 text-primary" /> Rotate secret</DialogTitle>
          <DialogDescription>
            Replace the encrypted value of <span className="font-mono font-medium text-foreground">{variable?.key}</span>. The old value is never shown or retained in plaintext; history records only that the secret was rotated.
          </DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-4">
          <div className="space-y-1.5">
            <div className="flex items-center justify-between">
              <Label htmlFor="rotate-value">New secret value</Label>
              <Button type="button" variant="ghost" size="sm" className="h-7 text-xs text-muted-foreground" onClick={() => setValue("value", randomSecret(), { shouldValidate: true, shouldDirty: true })}>
                <Dices /> Generate random
              </Button>
            </div>
            <Textarea id="rotate-value" rows={3} autoFocus spellCheck={false} autoComplete="off" placeholder="Paste or generate the new credential" className="font-mono text-[13px]" aria-invalid={!!errors.value} {...register("value")} />
            {errors.value ? <p className="text-xs text-destructive">{errors.value.message}</p> : null}
            <p className="text-[11px] text-muted-foreground">Generate values locally with your browser&apos;s cryptographic random source. The value is sent over TLS and encrypted immediately.</p>
          </div>
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="rotate-expiry">Next rotation reminder <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <DateTimePicker
                id="rotate-expiry"
                value={watch("expiresAt") ?? ""}
                onChange={(value) => setValue("expiresAt", value, { shouldDirty: true })}
                placeholder="No reminder"
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="rotate-message">Version message <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Input id="rotate-message" placeholder={`Rotated ${variable?.key ?? "secret"}`} {...register("message")} />
            </div>
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={isSubmitting}><RotateCw /> Rotate secret</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
