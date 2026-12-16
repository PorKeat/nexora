"use client";

import * as React from "react";
import { useRouter } from "next/navigation";
import { useQueryClient } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { Archive, ArchiveRestore, Save, Trash2 } from "lucide-react";
import { toast } from "sonner";
import { useProject } from "@/features/projects/project-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input, Textarea } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/dialog";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg } from "@/lib/auth";
import { formatDate } from "@/lib/utils";
import type { ProjectDetail } from "@/types/api";

const schema = z.object({
  name: z.string().trim().min(2, "Use at least 2 characters").max(120, "Use 120 characters or fewer"),
  description: z.string().trim().max(500, "Use 500 characters or fewer"),
});
type FormValues = z.infer<typeof schema>;

export default function ProjectSettingsPage() {
  const { project, projectId } = useProject();
  const queryClient = useQueryClient();
  const router = useRouter();
  const activeOrg = useActiveOrg();
  const [archiveOpen, setArchiveOpen] = React.useState(false);
  const [deleteOpen, setDeleteOpen] = React.useState(false);
  const [confirmText, setConfirmText] = React.useState("");
  const [busy, setBusy] = React.useState<"archive" | "delete" | null>(null);

  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting, isDirty },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { name: project.name, description: project.description ?? "" },
  });

  React.useEffect(() => {
    reset({ name: project.name, description: project.description ?? "" });
  }, [project.name, project.description, reset]);

  if (!project.capabilities.canManageProject) {
    return (
      <Card>
        <CardContent className="py-10 text-center text-sm text-muted-foreground">
          Project administrator access is required to view or change project settings.
        </CardContent>
      </Card>
    );
  }

  async function save(values: FormValues) {
    try {
      const updated = await apiFetch<ProjectDetail>(`/projects/${projectId}`, {
        method: "PATCH",
        body: { name: values.name, description: values.description },
      });
      queryClient.setQueryData(["project", projectId], updated);
      queryClient.invalidateQueries({ queryKey: ["projects", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["project-activity", projectId] });
      reset({ name: updated.name, description: updated.description ?? "" });
      toast.success("Project updated");
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  async function toggleArchive() {
    setBusy("archive");
    try {
      const nextStatus = project.status === "ARCHIVED" ? "ACTIVE" : "ARCHIVED";
      const updated = await apiFetch<ProjectDetail>(`/projects/${projectId}`, { method: "PATCH", body: { status: nextStatus } });
      queryClient.setQueryData(["project", projectId], updated);
      queryClient.invalidateQueries({ queryKey: ["projects", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["project-activity", projectId] });
      toast.success(nextStatus === "ARCHIVED" ? "Project archived — environments are now read-only" : "Project restored");
      setArchiveOpen(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(null);
    }
  }

  async function deleteProject() {
    setBusy("delete");
    try {
      await apiFetch<void>(`/projects/${projectId}`, { method: "DELETE" });
      queryClient.removeQueries({ queryKey: ["project", projectId] });
      queryClient.invalidateQueries({ queryKey: ["projects", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] });
      queryClient.invalidateQueries({ queryKey: ["organization", activeOrg.id] });
      toast.success(`${project.name} deleted`);
      router.replace("/app/projects");
    } catch (error) {
      toast.error(errorMessage(error));
      setBusy(null);
    }
  }

  const isArchived = project.status === "ARCHIVED";

  return (
    <div className="max-w-3xl space-y-5">
      <Card>
        <CardHeader>
          <CardTitle>General</CardTitle>
          <CardDescription>Project details shown across the dashboard. The slug is fixed after creation.</CardDescription>
        </CardHeader>
        <CardContent>
          <form noValidate onSubmit={handleSubmit(save)} className="space-y-4">
            <div className="grid gap-4 sm:grid-cols-[1fr_200px]">
              <div className="space-y-1.5">
                <Label htmlFor="settings-name">Project name</Label>
                <Input id="settings-name" aria-invalid={!!errors.name} {...register("name")} />
                {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
              </div>
              <div className="space-y-1.5">
                <Label htmlFor="settings-slug">Slug</Label>
                <Input id="settings-slug" value={project.slug} disabled readOnly className="font-mono text-[13px]" />
              </div>
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="settings-description">Description</Label>
              <Textarea id="settings-description" rows={3} aria-invalid={!!errors.description} {...register("description")} />
              {errors.description ? <p className="text-xs text-destructive">{errors.description.message}</p> : null}
            </div>
            <div className="flex items-center justify-between gap-3">
              <p className="text-xs text-muted-foreground">Created {formatDate(project.createdAt)}</p>
              <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}>
                <Save /> Save changes
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>

      <Card>
        <CardHeader>
          <CardTitle>Archive</CardTitle>
          <CardDescription>
            {isArchived
              ? "This project is archived. Environments are read-only until it is restored; all data remains intact."
              : "Archiving makes every environment read-only while preserving variables, history, members, and audit logs. You can restore at any time."}
          </CardDescription>
        </CardHeader>
        <CardContent className="flex justify-end">
          <Button variant="outline" onClick={() => setArchiveOpen(true)}>
            {isArchived ? <ArchiveRestore /> : <Archive />}
            {isArchived ? "Restore project" : "Archive project"}
          </Button>
        </CardContent>
      </Card>

      {project.capabilities.canDeleteProject ? (
        <Card className="border-destructive/30">
          <CardHeader>
            <CardTitle className="text-destructive">Danger zone</CardTitle>
            <CardDescription>
              Permanently delete this project and all of its environments, variables, version history, explicit access grants, and webhook-independent data. This cannot be undone.
            </CardDescription>
          </CardHeader>
          <CardContent className="flex justify-end">
            <Button variant="destructive-outline" onClick={() => { setConfirmText(""); setDeleteOpen(true); }}>
              <Trash2 /> Delete project
            </Button>
          </CardContent>
        </Card>
      ) : null}

      <AlertDialog open={archiveOpen} onOpenChange={setArchiveOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>{isArchived ? "Restore this project?" : "Archive this project?"}</AlertDialogTitle>
            <AlertDialogDescription>
              {isArchived
                ? "Project members will be able to edit variables again according to their roles and environment policies."
                : "All members immediately lose write access. Reads, CLI pulls, version history, and audit logs remain available."}
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction onClick={(e) => { e.preventDefault(); void toggleArchive(); }} disabled={busy === "archive"}>
              {isArchived ? "Restore project" : "Archive project"}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={deleteOpen} onOpenChange={setDeleteOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Delete {project.name}?</AlertDialogTitle>
            <AlertDialogDescription>
              This permanently deletes the project and all environments, variables, snapshots, and explicit access grants. API tokens bound to this project are revoked. This action cannot be undone.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <div className="space-y-1.5">
            <Label htmlFor="delete-confirm">Type <span className="font-mono font-semibold">{project.name}</span> to confirm</Label>
            <Input id="delete-confirm" value={confirmText} onChange={(e) => setConfirmText(e.target.value)} autoComplete="off" />
          </div>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction
              destructive
              disabled={confirmText !== project.name || busy === "delete"}
              onClick={(e) => { e.preventDefault(); void deleteProject(); }}
            >
              Delete permanently
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
