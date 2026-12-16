"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { Layers, Plus } from "lucide-react";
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
import type { EnvironmentDetail } from "@/types/api";

const schema = z.object({
  name: z.string().trim().min(1, "Name is required").max(80, "Use 80 characters or fewer"),
  slug: z.string().trim().regex(/^[a-z0-9][a-z0-9-]{0,58}$/, "Use lowercase letters, digits, and hyphens").optional().or(z.literal("")),
  type: z.enum(["DEVELOPMENT", "STAGING", "PRODUCTION", "TESTING", "CUSTOM"]),
  description: z.string().trim().max(300, "Use 300 characters or fewer").optional(),
  accessMode: z.enum(["OPEN", "RESTRICTED"]),
  revealPolicy: z.enum(["DEVELOPERS", "ADMINS", "EXPLICIT"]),
});
type FormValues = z.infer<typeof schema>;

export function CreateEnvironmentDialog({
  projectId,
  trigger,
}: {
  projectId: string;
  trigger?: React.ReactNode;
}) {
  const [open, setOpen] = React.useState(false);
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
    defaultValues: { name: "", slug: "", type: "CUSTOM", description: "", accessMode: "OPEN", revealPolicy: "DEVELOPERS" },
  });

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
      reset();
      setOpen(false);
      router.push(`/app/projects/${projectId}/environments/${created.id}`);
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  return (
    <Dialog open={open} onOpenChange={(next) => { setOpen(next); if (!next) reset(); }}>
      {trigger ? <DialogTrigger asChild>{trigger}</DialogTrigger> : null}
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>New environment</DialogTitle>
          <DialogDescription>Environments have independent variables, versions, permissions, and secret reveal policies.</DialogDescription>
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
                  { value: "CUSTOM", label: "Custom" },
                  { value: "DEVELOPMENT", label: "Development" },
                  { value: "STAGING", label: "Staging" },
                  { value: "TESTING", label: "Testing" },
                  { value: "PRODUCTION", label: "Production" },
                ]}
                value={watch("type")}
                onValueChange={(value) => setValue("type", value as FormValues["type"], { shouldDirty: true })}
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
                value={watch("accessMode")}
                onValueChange={(value) => setValue("accessMode", value as FormValues["accessMode"], { shouldDirty: true })}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="env-reveal">Secret reveal policy</Label>
              <Select
                id="env-reveal"
                options={[
                  { value: "DEVELOPERS", label: "Project developers & admins" },
                  { value: "ADMINS", label: "Project admins only" },
                  { value: "EXPLICIT", label: "Explicit per-member grants" },
                ]}
                value={watch("revealPolicy")}
                onValueChange={(value) => setValue("revealPolicy", value as FormValues["revealPolicy"], { shouldDirty: true })}
              />
            </div>
            <div className="space-y-1.5 sm:col-span-2">
              <Label htmlFor="env-description">Description <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Textarea id="env-description" rows={2} placeholder="What is this environment used for?" aria-invalid={!!errors.description} {...register("description")} />
            </div>
          </div>
          <p className="rounded-md border bg-muted/40 px-3 py-2 text-xs leading-relaxed text-muted-foreground">
            <Layers className="mr-1 inline h-3.5 w-3.5" />
            Organization admins always have full access. Project admins can manage policies and grants.
          </p>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>Cancel</Button>
            <Button type="submit" loading={isSubmitting}><Plus /> Create environment</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
