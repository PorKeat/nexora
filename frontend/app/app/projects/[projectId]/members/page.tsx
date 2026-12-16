"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Plus, Search, Trash2, UserPlus, Users } from "lucide-react";
import { toast } from "sonner";
import { useProject } from "@/features/projects/project-context";
import { Avatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { OrgRoleBadge, ProjectRoleBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { formatDate } from "@/lib/utils";
import type { ProjectMemberCandidate, ProjectMemberView, ProjectMembersView, ProjectRole } from "@/types/api";

const PROJECT_ROLES: Array<{ value: ProjectRole; label: string }> = [
  { value: "ADMIN", label: "Project admin" },
  { value: "DEVELOPER", label: "Developer" },
  { value: "VIEWER", label: "Viewer" },
];

function AddMemberDialog({
  open,
  onOpenChange,
  projectId,
  candidates,
  existingCount,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  projectId: string;
  candidates: ProjectMemberCandidate[];
  existingCount: number;
}) {
  const queryClient = useQueryClient();
  const [userId, setUserId] = React.useState("");
  const [role, setRole] = React.useState<ProjectRole>("DEVELOPER");
  const [submitting, setSubmitting] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setUserId(candidates[0]?.userId ?? "");
      setRole("DEVELOPER");
    }
  }, [open, candidates]);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!userId) {
      toast.error("Select an organization member to add");
      return;
    }
    setSubmitting(true);
    try {
      const added = await apiFetch<ProjectMemberView>(`/projects/${projectId}/members`, { method: "POST", body: { userId, role } });
      queryClient.invalidateQueries({ queryKey: ["project-members", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project-activity", projectId] });
      queryClient.invalidateQueries({ queryKey: ["projects"] });
      toast.success(`${added.name} added as ${role.toLowerCase()}`);
      onOpenChange(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="sm">
        <DialogHeader>
          <DialogTitle>Add project member</DialogTitle>
          <DialogDescription>
            Grant an existing organization member access to this project. Environment access follows each environment&apos;s policy.
          </DialogDescription>
        </DialogHeader>
        {candidates.length === 0 ? (
          <div className="rounded-lg border border-dashed bg-muted/30 px-4 py-6 text-center text-sm text-muted-foreground">
            {existingCount === 0 ? "No organization members available to add." : "Everyone in the organization already has project access or is an organization admin."}{" "}
            Invite people from the Team page first.
          </div>
        ) : (
          <form onSubmit={submit} className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="member-select">Organization member</Label>
              <Select
                id="member-select"
                value={userId}
                onChange={(e) => setUserId(e.target.value)}
                options={candidates.map((c) => ({ value: c.userId, label: `${c.name} · ${c.email} (${c.orgRole.toLowerCase()})` }))}
              />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="member-role">Project role</Label>
              <Select id="member-role" value={role} onChange={(e) => setRole(e.target.value as ProjectRole)} options={PROJECT_ROLES} />
              <p className="text-xs leading-relaxed text-muted-foreground">
                {role === "ADMIN" && "Can manage project settings, members, environments, and all access policies."}
                {role === "DEVELOPER" && "Can create environments and edit variables in open environments and any restricted environment they are granted."}
                {role === "VIEWER" && "Read-only access to open environments. Viewers can never reveal secrets."}
              </p>
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
              <Button type="submit" loading={submitting}><UserPlus /> Add member</Button>
            </DialogFooter>
          </form>
        )}
      </DialogContent>
    </Dialog>
  );
}

export default function ProjectMembersPage() {
  const { project, projectId } = useProject();
  const queryClient = useQueryClient();
  const [search, setSearch] = React.useState("");
  const [addOpen, setAddOpen] = React.useState(false);
  const [removing, setRemoving] = React.useState<ProjectMemberView | null>(null);
  const [busyId, setBusyId] = React.useState<string | null>(null);

  const query = useQuery<ProjectMembersView>({
    queryKey: ["project-members", projectId],
    queryFn: () => apiFetch<ProjectMembersView>(`/projects/${projectId}/members`),
  });

  const canManage = project.capabilities.canManageMembers;

  async function changeRole(member: ProjectMemberView, role: ProjectRole) {
    if (role === member.projectRole) return;
    setBusyId(member.userId);
    try {
      await apiFetch<ProjectMemberView>(`/projects/${projectId}/members/${member.userId}`, { method: "PATCH", body: { role } });
      queryClient.invalidateQueries({ queryKey: ["project-members", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project-activity", projectId] });
      toast.success(`${member.name} is now ${role.toLowerCase()}`);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  async function removeMember() {
    if (!removing) return;
    setBusyId(removing.userId);
    try {
      await apiFetch<void>(`/projects/${projectId}/members/${removing.userId}`, { method: "DELETE" });
      queryClient.invalidateQueries({ queryKey: ["project-members", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project", projectId] });
      queryClient.invalidateQueries({ queryKey: ["project-activity", projectId] });
      queryClient.invalidateQueries({ queryKey: ["projects"] });
      toast.success(`${removing.name} removed from project`);
      setRemoving(null);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  const filtered = (query.data?.members ?? []).filter((m) => {
    const q = search.trim().toLowerCase();
    return !q || m.name.toLowerCase().includes(q) || m.email.toLowerCase().includes(q);
  });

  return (
    <div className="space-y-4">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div>
          <h2 className="text-sm font-semibold tracking-tight">Project members</h2>
          <p className="mt-0.5 text-xs text-muted-foreground">
            Organization owners and admins already have full access to every project. Explicit members below can be fine-tuned per environment.
          </p>
        </div>
        {canManage ? (
          <Button size="sm" onClick={() => setAddOpen(true)}><Plus /> Add member</Button>
        ) : null}
      </div>

      <Card>
        <CardContent className="p-0">
          <div className="flex items-center gap-2 border-b p-3">
            <div className="relative w-full max-w-xs">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
              <Input placeholder="Search members…" value={search} onChange={(e) => setSearch(e.target.value)} className="h-8 pl-8 text-xs" aria-label="Search project members" />
            </div>
            {query.data ? <span className="ml-auto text-xs text-muted-foreground">{query.data.members.length} explicit member{query.data.members.length === 1 ? "" : "s"}</span> : null}
          </div>

          {query.isLoading ? (
            <div className="space-y-3 p-5">
              {Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}
            </div>
          ) : query.isError ? (
            <ErrorState className="border-0" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : filtered.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={<Users className="h-5 w-5" />}
              title={query.data?.members.length === 0 ? "No explicit project members" : "No members match your search"}
              description={query.data?.members.length === 0 ? (canManage ? "Add developers and viewers from your organization so they can work in this project." : "A project admin can add you as a project member.") : "Try a different name or email."}
              action={canManage && query.data?.members.length === 0 ? <Button size="sm" onClick={() => setAddOpen(true)}><Plus /> Add member</Button> : undefined}
            />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-sm">
                <thead>
                  <tr className="border-b bg-muted/40 text-left text-[11px] text-muted-foreground">
                    <th className="px-4 py-2.5 font-medium">Member</th>
                    <th className="px-4 py-2.5 font-medium">Organization role</th>
                    <th className="px-4 py-2.5 font-medium">Project role</th>
                    <th className="px-4 py-2.5 font-medium">Added</th>
                    {canManage ? <th className="px-4 py-2.5 text-right font-medium">Actions</th> : null}
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {filtered.map((member) => (
                    <tr key={member.userId} className="hover:bg-accent/30">
                      <td className="px-4 py-3">
                        <div className="flex items-center gap-3">
                          <Avatar name={member.name} />
                          <div className="min-w-0">
                            <div className="truncate text-[13px] font-medium">{member.name}</div>
                            <div className="truncate text-xs text-muted-foreground">{member.email}</div>
                          </div>
                        </div>
                      </td>
                      <td className="px-4 py-3"><OrgRoleBadge role={member.orgRole} /></td>
                      <td className="px-4 py-3">
                        {member.implicitAdmin ? (
                          <div className="flex items-center gap-2">
                            <Badge variant="orange">Full access</Badge>
                            <span className="hidden text-[11px] text-muted-foreground lg:inline">Organization admin</span>
                          </div>
                        ) : canManage ? (
                          <Select
                            aria-label={`Project role for ${member.name}`}
                            className="h-8 w-[150px] text-xs"
                            value={member.projectRole}
                            disabled={busyId === member.userId}
                            onChange={(e) => void changeRole(member, e.target.value as ProjectRole)}
                            options={PROJECT_ROLES}
                          />
                        ) : (
                          <ProjectRoleBadge role={member.projectRole} />
                        )}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{formatDate(member.joinedAt, false)}</td>
                      {canManage ? (
                        <td className="px-4 py-3 text-right">
                          {member.implicitAdmin ? (
                            <span className="text-xs text-muted-foreground">Managed via organization</span>
                          ) : (
                            <Button variant="ghost" size="icon-sm" aria-label={`Remove ${member.name}`} onClick={() => setRemoving(member)} disabled={busyId === member.userId}>
                              <Trash2 className="text-muted-foreground hover:text-destructive" />
                            </Button>
                          )}
                        </td>
                      ) : null}
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      {canManage ? (
        <AddMemberDialog open={addOpen} onOpenChange={setAddOpen} projectId={projectId} candidates={query.data?.candidates ?? []} existingCount={query.data?.members.length ?? 0} />
      ) : null}

      <AlertDialog open={!!removing} onOpenChange={(open) => !open && setRemoving(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Remove {removing?.name} from this project?</AlertDialogTitle>
            <AlertDialogDescription>
              They immediately lose access to every environment in this project, including any explicit environment grants. Their organization membership stays unchanged.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive onClick={(e) => { e.preventDefault(); void removeMember(); }} disabled={busyId === removing?.userId}>
              Remove member
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
