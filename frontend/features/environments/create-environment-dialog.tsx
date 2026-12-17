"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { Check, Lock, Plus, ShieldCheck, Sparkles, TriangleAlert, Unlock, UserCheck, Users } from "lucide-react";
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
import { cn, titleCase } from "@/lib/utils";
import type { AccessMode, EnvironmentDetail, EnvironmentType, RevealPolicy } from "@/types/api";
import {
  policyWarning,
  recommendedPolicy,
  type EnvironmentPolicy,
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

const ACCESS_OPTIONS: Array<{
  value: AccessMode;
  title: string;
  description: string;
  icon: React.ComponentType<{ className?: string }>;
}> = [
  { value: "OPEN", title: "Open", description: "All project members can read. Developers can write.", icon: Unlock },
  { value: "RESTRICTED", title: "Restricted", description: "Only admins and explicitly granted members have access.", icon: Lock },
];

const REVEAL_OPTIONS: Array<{
  value: RevealPolicy;
  title: string;
  description: string;
  icon: React.ComponentType<{ className?: string }>;
}> = [
  { value: "DEVELOPERS", title: "Developers & admins", description: "Environment developers and admins can reveal secrets.", icon: Users },
  { value: "ADMINS", title: "Admins only", description: "Only organization and project admins can reveal secrets.", icon: ShieldCheck },
  { value: "EXPLICIT", title: "Explicit grants", description: "Only members granted reveal access can reveal secrets.", icon: UserCheck },
];

function PolicyOption({
  selected,
  onSelect,
  icon: Icon,
  title,
  description,
}: {
  selected: boolean;
  onSelect: () => void;
  icon: React.ComponentType<{ className?: string }>;
  title: string;
  description: string;
}) {
  return (
    <button
      type="button"
      role="radio"
      aria-checked={selected}
      onClick={onSelect}
      className={cn(
        "group flex items-start gap-2.5 rounded-lg border p-3 text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
        selected
          ? "border-primary/50 bg-primary/[0.05] ring-1 ring-primary/15"
          : "border-border/80 bg-background hover:border-border hover:bg-accent/30",
      )}
    >
      <span
        className={cn(
          "mt-0.5 flex h-7 w-7 shrink-0 items-center justify-center rounded-md border transition-colors",
          selected
            ? "border-primary/30 bg-primary/15 text-primary"
            : "border-border bg-muted/40 text-muted-foreground group-hover:text-foreground",
        )}
      >
        <Icon className="h-3.5 w-3.5" />
      </span>
      <span className="min-w-0 flex-1">
        <span className="flex items-center justify-between gap-2">
          <span className="text-[12.5px] font-medium leading-tight text-foreground">{title}</span>
          {selected ? <Check className="h-3.5 w-3.5 shrink-0 text-primary" /> : null}
        </span>
        <span className="mt-1 block text-[11px] leading-relaxed text-muted-foreground">{description}</span>
      </span>
    </button>
  );
}

function recommendationLabel(policy: EnvironmentPolicy): string {
  const access = policy.accessMode === "RESTRICTED" ? "Restricted access" : "Open access";
  const reveal =
    policy.revealPolicy === "EXPLICIT"
      ? "explicit reveal"
      : policy.revealPolicy === "ADMINS"
        ? "admin reveal"
        : "developer reveal";
  return `${access} + ${reveal}`;
}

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
    const nextType = value as EnvironmentType;
    setValue("type", nextType, { shouldDirty: true });
    if (!policyEdited) {
      const preset = recommendedPolicy(nextType);
      setValue("accessMode", preset.accessMode, { shouldDirty: true });
      setValue("revealPolicy", preset.revealPolicy, { shouldDirty: true });
    }
  }

  function chooseAccessMode(next: AccessMode) {
    if (next === accessMode) return;
    setValue("accessMode", next, { shouldDirty: true });
    setPolicyEdited(true);
  }

  function chooseRevealPolicy(next: RevealPolicy) {
    if (next === revealPolicy) return;
    setValue("revealPolicy", next, { shouldDirty: true });
    setPolicyEdited(true);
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
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle>New environment</DialogTitle>
          <DialogDescription>Configure access, reveal policy, and metadata.</DialogDescription>
        </DialogHeader>
        <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-5">
          <div className="grid gap-4 sm:grid-cols-[minmax(0,1.35fr)_minmax(0,1fr)_minmax(0,0.95fr)]">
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
          </div>

          <div className="space-y-4 rounded-lg border border-border/70 bg-muted/20 p-4">
            <div className="space-y-2">
              <Label>Access mode</Label>
              <div className="grid gap-2 sm:grid-cols-2" role="radiogroup" aria-label="Access mode">
                {ACCESS_OPTIONS.map((option) => (
                  <PolicyOption
                    key={option.value}
                    selected={accessMode === option.value}
                    onSelect={() => chooseAccessMode(option.value)}
                    icon={option.icon}
                    title={option.title}
                    description={option.description}
                  />
                ))}
              </div>
            </div>

            <div className="space-y-2">
              <Label>Secret reveal policy</Label>
              <div className="grid gap-2 sm:grid-cols-3" role="radiogroup" aria-label="Secret reveal policy">
                {REVEAL_OPTIONS.map((option) => (
                  <PolicyOption
                    key={option.value}
                    selected={revealPolicy === option.value}
                    onSelect={() => chooseRevealPolicy(option.value)}
                    icon={option.icon}
                    title={option.title}
                    description={option.description}
                  />
                ))}
              </div>
            </div>

            <div
              className={cn(
                "flex flex-wrap items-center justify-between gap-2 rounded-md border border-dashed px-3 py-2 text-[11.5px]",
                presetApplied ? "border-success/25 bg-success/[0.04]" : "border-border bg-background/60",
              )}
            >
              <span className="flex items-center gap-2 text-muted-foreground">
                <Sparkles className="h-3.5 w-3.5 shrink-0 text-primary" />
                <span>
                  Recommended for {titleCase(currentType)}:{" "}
                  <span className="font-medium text-foreground">{recommendationLabel(recommended)}</span>
                </span>
              </span>
              {presetApplied ? (
                <span className="inline-flex shrink-0 items-center gap-1 text-[11px] font-medium text-success">
                  <Check className="h-3.5 w-3.5" /> Applied
                </span>
              ) : (
                <Button type="button" variant="outline" size="sm" onClick={applyRecommended} className="h-7 px-2.5 text-[11.5px]">
                  Apply
                </Button>
              )}
            </div>

            {warning ? (
              <p className="flex items-start gap-1.5 rounded-md border border-warning/30 bg-warning/10 px-3 py-2 text-[11px] leading-relaxed">
                <TriangleAlert className="mt-0.5 h-3.5 w-3.5 shrink-0 text-warning" />
                <span>{warning}</span>
              </p>
            ) : null}
          </div>

          <div className="space-y-1.5">
            <Label htmlFor="env-description">Description <span className="font-normal text-muted-foreground">(optional)</span></Label>
            <Textarea id="env-description" rows={2} placeholder="What is this environment used for?" aria-invalid={!!errors.description} {...register("description")} />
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
