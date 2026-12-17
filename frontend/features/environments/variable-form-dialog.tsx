"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { KeyRound, Lock, Save } from "lucide-react";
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
import { Select } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { cn, fromDateTimeLocal, toDateTimeLocal } from "@/lib/utils";
import type { ValueType, VariableView } from "@/types/api";

const VALUE_TYPES: Array<{ value: ValueType; label: string }> = [
  { value: "STRING", label: "String — any text" },
  { value: "NUMBER", label: "Number — integer or decimal" },
  { value: "BOOLEAN", label: "Boolean — true or false" },
  { value: "JSON", label: "JSON — object, array, or scalar" },
  { value: "URL", label: "URL — http:// or https://" },
];

const schema = z
  .object({
    key: z
      .string()
      .trim()
      .min(1, "Variable name is required")
      .max(128, "Use 128 characters or fewer")
      .regex(/^[A-Za-z_][A-Za-z0-9_]*$/, "Start with a letter or underscore; use only letters, digits, and underscores"),
    value: z.string(),
    valueType: z.enum(["STRING", "NUMBER", "BOOLEAN", "JSON", "URL"]),
    isSecret: z.boolean(),
    description: z.string().trim().max(500, "Use 500 characters or fewer"),
    tags: z.string(),
    expiresAt: z.string(),
    message: z.string().trim().max(500, "Use 500 characters or fewer"),
  })
  .superRefine((values, ctx) => {
    if (values.tags.trim()) {
      const tags = values.tags.split(",").map((t) => t.trim()).filter(Boolean);
      if (tags.length > 10) ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["tags"], message: "Use at most 10 tags" });
      if (tags.some((t) => t.length > 32)) ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["tags"], message: "Each tag must be 32 characters or fewer" });
    }
    if (values.value === "") return;
    if (values.valueType === "NUMBER" && !/^-?\d+(\.\d+)?([eE][+-]?\d+)?$/.test(values.value.trim())) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["value"], message: "Enter a valid number, like 5432 or 12.5" });
    }
    if (values.valueType === "BOOLEAN" && !/^(true|false)$/i.test(values.value.trim())) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["value"], message: "Enter true or false" });
    }
    if (values.valueType === "JSON") {
      try {
        JSON.parse(values.value);
      } catch {
        ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["value"], message: "Enter valid JSON" });
      }
    }
    if (values.valueType === "URL") {
      try {
        const url = new URL(values.value.trim());
        if (url.protocol !== "http:" && url.protocol !== "https:") throw new Error("scheme");
      } catch {
        ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["value"], message: "Enter a valid http:// or https:// URL" });
      }
    }
  });
type FormValues = z.infer<typeof schema>;

export function VariableFormDialog({
  mode,
  environmentId,
  variable,
  baseVersion,
  open,
  onOpenChange,
  canReveal = true,
}: {
  mode: "create" | "edit";
  environmentId: string;
  variable?: VariableView;
  baseVersion?: number;
  open: boolean;
  onOpenChange: (open: boolean) => void;
  canReveal?: boolean;
}) {
  const queryClient = useQueryClient();
  const {
    register,
    handleSubmit,
    reset,
    watch,
    setValue,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: {
      key: "",
      value: "",
      valueType: "STRING",
      isSecret: false,
      description: "",
      tags: "",
      expiresAt: "",
      message: "",
    },
  });

  React.useEffect(() => {
    if (!open) return;
    if (mode === "edit" && variable) {
      reset({
        key: variable.key,
        value: variable.isSecret ? "" : (variable.value ?? ""),
        valueType: variable.valueType,
        isSecret: variable.isSecret,
        description: variable.description ?? "",
        tags: (variable.tags ?? []).join(", "),
        expiresAt: toDateTimeLocal(variable.expiresAt),
        message: "",
      });
    } else {
      reset({ key: "", value: "", valueType: "STRING", isSecret: false, description: "", tags: "", expiresAt: "", message: "" });
    }
  }, [open, mode, variable, reset]);

  const isSecret = watch("isSecret");
  const valueType = watch("valueType");
  const editingSecret = mode === "edit" && !!variable?.isSecret;
  const secretLocked = editingSecret && !canReveal;

  async function onSubmit(values: FormValues) {
    const tags = values.tags.split(",").map((t) => t.trim()).filter(Boolean);
    const expiresIso = fromDateTimeLocal(values.expiresAt);
    try {
      if (mode === "create") {
        await apiFetch<VariableView>(`/environments/${environmentId}/variables`, {
          method: "POST",
          body: {
            key: values.key,
            value: values.value,
            valueType: values.valueType,
            isSecret: values.isSecret,
            description: values.description,
            tags,
            expiresAt: expiresIso ?? undefined,
            message: values.message || undefined,
          },
        });
        toast.success(`${values.key} added`);
      } else if (variable) {
        const body: Record<string, unknown> = {
          key: values.key,
          valueType: values.valueType,
          isSecret: values.isSecret,
          description: values.description,
          tags,
          message: values.message || undefined,
        };
        if (baseVersion !== undefined) {
          body.baseVersion = baseVersion;
        }
        // For an existing secret, an empty field means "keep the current value".
        if (!(editingSecret && values.value === "")) {
          body.value = values.value;
        }
        if (expiresIso) {
          body.expiresAt = expiresIso;
        } else if (variable.expiresAt) {
          body.clearExpiry = true;
        }
        await apiFetch<VariableView>(`/environments/${environmentId}/variables/${variable.id}`, { method: "PATCH", body });
        toast.success(`${values.key} updated`);
      }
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
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            {mode === "create" ? <KeyRound className="h-4 w-4 text-primary" /> : <Save className="h-4 w-4 text-primary" />}
            {mode === "create" ? "Add variable" : `Edit ${variable?.key ?? "variable"}`}
          </DialogTitle>
          <DialogDescription>
            {mode === "create"
              ? "Variables are encrypted at rest when marked secret. Secret values are never shown again after saving unless you have reveal permission."
              : secretLocked
                ? "Reveal access is required to change a secret's key, value, type, or classification. Metadata can still be updated."
                : "Leave the value blank on a secret variable to keep its current value. Saving creates a new version."}
          </DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-[1.25fr_0.75fr]">
            <div className="space-y-1.5">
              <Label htmlFor="var-key">Variable name</Label>
              <Input id="var-key" placeholder="VARIABLE_NAME" autoFocus={mode === "create"} disabled={secretLocked} className="font-mono text-[13px]" autoCapitalize="characters" spellCheck={false} aria-invalid={!!errors.key} {...register("key")} />
              {errors.key ? <p className="text-xs text-destructive">{errors.key.message}</p> : <p className="text-[11px] text-muted-foreground">Letters, digits, and underscores. Standard .env syntax.</p>}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="var-type">Value type</Label>
              <Select id="var-type" options={VALUE_TYPES} value={valueType} disabled={secretLocked} onValueChange={(value) => setValue("valueType", value as ValueType, { shouldDirty: true })} />
            </div>
          </div>

          <div className="space-y-1.5">
            <div className="flex items-center justify-between gap-2">
              <Label htmlFor="var-value">Value</Label>
              <label className={cn("flex items-center gap-2 text-xs text-muted-foreground", secretLocked ? "cursor-not-allowed opacity-60" : "cursor-pointer")}>
                <Lock className={`h-3.5 w-3.5 ${isSecret ? "text-primary" : ""}`} />
                Secret value
                <Switch checked={isSecret} disabled={secretLocked} onCheckedChange={(checked) => setValue("isSecret", checked, { shouldDirty: true })} aria-label="Mark as secret" />
              </label>
            </div>
            <Textarea
              id="var-value"
              rows={3}
              disabled={secretLocked}
              spellCheck={false}
              autoComplete="off"
              placeholder={editingSecret ? "Leave blank to keep the current secret value" : isSecret ? "Enter the secret value — it will be stored encrypted" : valueType === "JSON" ? '{"key":"value"}' : valueType === "URL" ? "https://service.internal" : "Value"}
              className="font-mono text-[13px]"
              aria-invalid={!!errors.value}
              {...register("value")}
            />
            {errors.value ? <p className="text-xs text-destructive">{errors.value.message}</p> : null}
            {secretLocked ? (
              <p className="flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
                <Lock className="mt-0.5 h-3 w-3 shrink-0 text-primary" />
                Locked by policy: reveal access is required to change secret material.
              </p>
            ) : isSecret ? (
              <p className="flex items-start gap-1.5 text-[11px] leading-relaxed text-muted-foreground">
                <Lock className="mt-0.5 h-3 w-3 shrink-0 text-primary" />
                Encrypted with AES-256-GCM before storage. Lists and history show only a mask; revealing requires permission and is audited.
              </p>
            ) : (
              <p className="text-[11px] text-muted-foreground">Non-secret values are configuration and are visible to anyone who can read this environment.</p>
            )}
          </div>

          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="var-description">Description <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Input id="var-description" placeholder="What is this used for?" aria-invalid={!!errors.description} {...register("description")} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="var-tags">Tags <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Input id="var-tags" placeholder="tag-one, tag-two" aria-invalid={!!errors.tags} {...register("tags")} />
              {errors.tags ? <p className="text-xs text-destructive">{errors.tags.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="var-expires">Rotation reminder <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <DateTimePicker
                id="var-expires"
                value={watch("expiresAt") ?? ""}
                onChange={(value) => setValue("expiresAt", value, { shouldDirty: true })}
                placeholder="No reminder"
              />
              <p className="text-[11px] text-muted-foreground">Used to flag credentials that should be rotated soon.</p>
            </div>
            {mode === "edit" ? (
              <div className="space-y-1.5">
                <Label htmlFor="var-message">Version message <span className="font-normal text-muted-foreground">(optional)</span></Label>
                <Input id="var-message" placeholder="Why are you changing this?" {...register("message")} />
              </div>
            ) : null}
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={isSubmitting}>
              {mode === "create" ? <><KeyRound /> Add variable</> : <><Save /> Save changes</>}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
