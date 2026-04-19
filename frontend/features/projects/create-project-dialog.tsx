"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { FolderPlus } from "lucide-react";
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
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import type { ProjectDetail } from "@/types/api";

const schema = z.object({
  name: z.string().trim().min(2, "Use at least 2 characters").max(120, "Use 120 characters or fewer"),
  slug: z
    .string()
    .trim()
    .regex(/^[a-z0-9][a-z0-9-]{0,58}$/i, "Use letters, digits, and hyphens only")
    .optional()
    .or(z.literal("")),
  description: z.string().trim().max(500, "Use 500 characters or fewer").optional(),
  createDefaultEnvironments: z.boolean(),
});
type FormValues = z.infer<typeof schema>;

export function CreateProjectDialog({
  trigger,
  open,
  onOpenChange,
}: {
  trigger?: React.ReactNode;
  open?: boolean;
  onOpenChange?: (open: boolean) => void;
}) {
  const [internalOpen, setInternalOpen] = React.useState(false);
  const isControlled = open !== undefined;
  const actualOpen = isControlled ? open : internalOpen;
  const setOpen = (value: boolean) => {
    if (!isControlled) setInternalOpen(value);
    onOpenChange?.(value);
  };
  const activeOrg = useActiveOrg();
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
    defaultValues: { name: "", slug: "", description: "", createDefaultEnvironments: true },
  });

  async function onSubmit(values: FormValues) {
    try {
      const created = await apiFetch<ProjectDetail>(`/organizations/${activeOrg.id}/projects`, {
        method: "POST",
        body: {
          name: values.name,
          slug: values.slug ? values.slug.toLowerCase() : undefined,
          description: values.description ?? "",
          createDefaultEnvironments: values.createDefaultEnvironments,
        },
      });
      queryClient.invalidateQueries({ queryKey: ["projects", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["organization", activeOrg.id] });
      toast.success(`${created.name} created`);
      reset();
      setOpen(false);
      router.push(`/app/projects/${created.id}`);
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  return (
    <Dialog open={actualOpen} onOpenChange={(next) => { setOpen(next); if (!next) reset(); }}>
      {trigger ? <DialogTrigger asChild>{trigger}</DialogTrigger> : null}
      <DialogContent size="md">
        <DialogHeader>
          <DialogTitle>Create project</DialogTitle>
          <DialogDescription>A project groups environments like Development, Staging, and Production. You&apos;ll be its project admin.</DialogDescription>
        </DialogHeader>
        <form onSubmit={handleSubmit(onSubmit)} className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5 sm:col-span-2">
              <Label htmlFor="project-name">Project name</Label>
              <Input id="project-name" placeholder="Payments API" autoFocus aria-invalid={!!errors.name} {...register("name")} />
              {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="project-slug">Slug <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Input id="project-slug" placeholder="payments-api" className="font-mono text-[13px]" aria-invalid={!!errors.slug} {...register("slug")} />
              {errors.slug ? <p className="text-xs text-destructive">{errors.slug.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label>Environments</Label>
              <div className="flex h-9 items-center justify-between rounded-md border bg-background px-3">
                <span className="text-xs text-muted-foreground">Start with Dev, Staging, Production</span>
                <Switch checked={watch("createDefaultEnvironments")} onCheckedChange={(checked) => setValue("createDefaultEnvironments", checked)} aria-label="Create default environments" />
              </div>
            </div>
            <div className="space-y-1.5 sm:col-span-2">
              <Label htmlFor="project-description">Description <span className="font-normal text-muted-foreground">(optional)</span></Label>
              <Textarea id="project-description" rows={2} placeholder="What does this project configure?" aria-invalid={!!errors.description} {...register("description")} />
              {errors.description ? <p className="text-xs text-destructive">{errors.description.message}</p> : null}
            </div>
          </div>
          {watch("createDefaultEnvironments") ? (
            <p className="rounded-md border bg-muted/40 px-3 py-2 text-xs leading-relaxed text-muted-foreground">
              Production starts <span className="font-medium text-foreground">restricted</span> with an <span className="font-medium text-foreground">admin-only reveal</span> policy. You can grant developers explicit access later.
            </p>
          ) : null}
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => setOpen(false)}>Cancel</Button>
            <Button type="submit" loading={isSubmitting}><FolderPlus /> Create project</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
