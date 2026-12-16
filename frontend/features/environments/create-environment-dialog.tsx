"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { Check, Plus, TriangleAlert } from "lucide-react";
import { toast } from "sonner";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
  DialogTrigger,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Input, Textarea } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { apiFetch, errorMessage } from "@/lib/api";
import { titleCase } from "@/lib/utils";
import type { EnvironmentDetail } from "@/types/api";
import {
  accessModeDescription,
  policySummary,
  policyWarning,
  recommendedPolicy,
  revealPolicyDescription,
} from "@/features/environments/policy-presets";

const schema = z.object({
  name: z.string().trim().min(1, "Name is required").max(80, "Use 80 characters or fewer"),
  slug: z.string().trim().regex(/^[a-z0-9][a-z0-9-]{0,58}$/, "Use lowercase letters, digits, and hyphens").optional().or(z.literal("")),
  type: z.enum(["DEVELOPMENT", "STAGING", "PRODUCTION", "TESTING", "CUSTOM"]),
  description: z.string().trim().max(300, "Use 300 characters or fewer").optional(),
  accessMode: z.enum(["OPEN", "RESTRICTED"]),
  revealPolicy: z.enum(["DEVELOPERS", "ADMINS", "EXPLICIT"]),
});
type FormValues = z.infer<typeof schema>;

const DEFAULT_TYPE = "CUSTOM" as const;
const DEFAULT_POLICY = recommendedPolicy(DEFAULT_TYPE);

export function CreateEnvironmentDialog({
  projectId,
  trigger,
}: {
  projectId: string;
  trigger?: React.ReactNode;
}) {
  const [open, setOpen] = React.useState(false);
  const [policyEdited, setPolicyEdited] = React.useState(false);
  const queryClient = useQueryClient();
  const router = useRouter();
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
      name: "",
      slug: "",
      type: DEFAULT_TYPE,
      description: "",
      accessMode: DEFAULT_POLICY.accessMode,
      revealPolicy: DEFAULT_POLICY.revealPolicy,
    },
  });

  const currentType = watch("type");
  const accessMode = watch("accessMode");
  const revealPolicy = watch("revealPolicy");
  const recommended = recommendedPolicy(currentType);
  const presetApplied = accessMode === recommended.accessMode && revealPolicy === recommended.revealPolicy;
  const warning = policyEdited ? policyWarning(currentType, accessMode, revealPolicy) : null;

  function resetDialog() {
    reset();
    setPolicyEdited(false);
  }

  function applyRecommended() {
    const preset = recommendedPolicy(currentType);
    setValue("accessMode", preset.accessMode, { shouldDirty: true });
    setValue("revealPolicy", preset.revealPolicy, { shouldDirty: true });
    setPolicyEdited(false);
  }

  function changeType(value: string) {
    const nextType = value as FormValues["type"];
    setValue("type", nextType, { shouldDirty: true });
    if (!policyEdited) {
      const preset = recommendedPolicy(nextType);
      setValue("accessMode", preset.accessMode, { shouldDirty: true });
      setValue("revealPolicy", preset.revealPolicy, { shouldDirty: true });
    }
  }

  async function onSubmit(values: FormValues) {
    try {
      const created = await apiFetch<EnvironmentDetail>(`/projects/${projectId}/environments`, {
        method: "POST",
        body: {
          name: values.name,
          slug: values.slug ? values.slug.toLowerCase() : undefined,
          type: values.type,
          description: values.description ?? "",
          accessMode: values.accessMode,
          revealPolicy: values.revealPolicy,
        },
      });
      queryClient.invalidateQueries({ queryKey: ["project", projectId] });
      queryClient.invalidateQueries({ queryKey: ["projects"] });
      queryClient.invalidateQueries({ queryKey: ["dashboard"] });
      queryClient.invalidateQueries({ queryKey: ["access-overview"] });
      toast.success(`${created.name} environment created`);
      resetDialog();
      setOpen(false);
      router.push(`/app/projects/${projectId}/environments/${created.id}`);
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  return (
    <Dialog open={open} onOpenChange={(next) => { setOpen(next); if (!next) resetDialog(); }}>
      {trigger ? <DialogTrigger asChild>{trigger}</DialogTrigger> : null}
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>New environment</DialogTitle>
          <DialogDescription>Configure access, reveal policy, and metadata.</DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="env-name">Name</Label>
              <Input id="env-name" placeholder="Environment name" autoFocus aria-invalid={!!errors.name} {...register("name")} />
              {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="env-slug">Slug <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Input id="env-slug" placeholder="environment-slug" className="font-mono text-[13px]" aria-invalid={!!errors.slug} {...register("slug")} />
              {errors.slug ? <p className="text-xs text-destructive">{errors.slug.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="env-type">Type</Label>
              <Select
                id="env-type"
                options={[
                  { value: "DEVELOPMENT", label: "Development" },
                  { value: "TESTING", label: "Testing" },
                  { value: "STAGING", label: "Staging" },
                  { value: "PRODUCTION", label: "Production" },
                  { value: "CUSTOM", label: "Custom" },
                ]}
                value={currentType}
                onValueChange={changeType}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="env-access">Access mode</Label>
              <Select
                id="env-access"
                options={[
                  { value: "OPEN", label: "Open — all project members" },
                  { value: "RESTRICTED", label: "Restricted — explicit grants" },
                ]}
                value={accessMode}
                onValueChange={(value) => {
                  setValue("accessMode", value as FormValues["accessMode"], { shouldDirty: true });
                  setPolicyEdited(true);
                }}
              />
              <p className="text-[11px] text-muted-foreground">{accessModeDescription(accessMode)}</p>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="env-reveal">Secret reveal policy</Label>
              <Select
                id="env-reveal"
                options={[
                  { value: "DEVELOPERS", label: "Developers & admins" },
                  { value: "ADMINS", label: "Admins only" },
                  { value: "EXPLICIT", label: "Explicit grants only" },
                ]}
                value={revealPolicy}
                onValueChange={(value) => {
                  setValue("revealPolicy", value as FormValues["revealPolicy"], { shouldDirty: true });
                  setPolicyEdited(true);
                }}
              />
              <p className="text-[11px] text-muted-foreground">{revealPolicyDescription(revealPolicy)}</p>
            </div>
            <div className="space-y-1.5">
              <Label className="text-muted-foreground">Recommended for {titleCase(currentType)}</Label>
              <div className="flex h-9 items-center justify-between gap-2 rounded-md border border-dashed bg-muted/25 px-3 text-xs">
                <span className="truncate">{policySummary(recommended)}</span>
                {presetApplied ? (
                  <span className="inline-flex shrink-0 items-center gap-1 text-[11px] font-medium text-success">
                    <Check className="h-3.5 w-3.5" /> Applied
                  </span>
                ) : (
                  <button type="button" onClick={applyRecommended} className="shrink-0 text-[11px] font-medium text-primary hover:underline">
                    Apply
                  </button>
                )}
              </div>
              <p className="text-[11px] text-muted-foreground">Admins always have full access.</p>
            </div>
            {warning ? (
              <p className="flex items-start gap-1.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2 text-[11px] leading-relaxed sm:col-span-2">
                <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                <span>{warning}</span>
              </p>
            ) : null}
            <div className="space-y-1.5 sm:col-span-2">
              <Label htmlFor="env-description">Description <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Textarea id="env-description" rows={2} placeholder="What is this environment used for?" aria-invalid={!!errors.description} {...register("description")} />
            </div>
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => { setOpen(false); resetDialog(); }}>Cancel</Button>
            <Button type="submit" loading={isSubmitting}><Plus /> Create environment</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
