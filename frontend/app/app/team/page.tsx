"use client";

import * as React from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Clock, KeyRound, MailPlus, Search, Send, ShieldCheck, Trash2, UserPlus, Users, X } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { Avatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { CopyButton } from "@/components/ui/copy-button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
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
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { OrgRoleBadge } from "@/components/domain";
import { apiFetch, errorMessage } from "@/lib/api";
import { canManageOrg, useActiveOrg, useAuth } from "@/lib/auth";
import { formatDate, formatRelative, titleCase } from "@/lib/utils";
import type { InvitationCreated, InvitationView, OrgMember, OrgRole } from "@/types/api";

function InviteDialog({
  open,
  onOpenChange,
  orgId,
  canGrantOwner,
  onCreated,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  orgId: string;
  canGrantOwner: boolean;
  onCreated: (invite: InvitationCreated) => void;
}) {
  const queryClient = useQueryClient();
  const [email, setEmail] = React.useState("");
  const [role, setRole] = React.useState<OrgRole>("DEVELOPER");
  const [submitting, setSubmitting] = React.useState(false);

  React.useEffect(() => {
    if (open) {
      setEmail("");
      setRole("DEVELOPER");
    }
  }, [open]);

  async function submit(event: React.FormEvent) {
    event.preventDefault();
    if (!/^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(email.trim())) {
      toast.error("Enter a valid email address");
      return;
    }
    setSubmitting(true);
    try {
      const created = await apiFetch<InvitationCreated>(`/organizations/${orgId}/invitations`, {
        method: "POST",
        body: { email: email.trim(), role },
      });
      queryClient.invalidateQueries({ queryKey: ["invitations", orgId] });
      queryClient.invalidateQueries({ queryKey: ["organization", orgId] });
      onCreated(created);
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
          <DialogTitle>Invite team member</DialogTitle>
          <DialogDescription>Create a single-use invitation link for an email address. You&apos;ll share the link directly — Nexora never emails it automatically in this deployment.</DialogDescription>
        </DialogHeader>
        <form onSubmit={submit} className="space-y-4">
          <div className="space-y-1.5">
            <Label htmlFor="invite-email">Email address</Label>
            <Input id="invite-email" type="email" placeholder="teammate@company.com" autoFocus value={email} onChange={(e) => setEmail(e.target.value)} />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="invite-role">Organization role</Label>
            <Select
              id="invite-role"
              value={role}
              onChange={(e) => setRole(e.target.value as OrgRole)}
              options={[
                ...(canGrantOwner ? [{ value: "OWNER", label: "Owner — full control including billing-level access" }] : []),
                { value: "ADMIN", label: "Admin — manage members, projects, security" },
                { value: "DEVELOPER", label: "Developer — create projects and manage config" },
                { value: "VIEWER", label: "Viewer — read-only project access" },
              ]}
            />
            <p className="text-[11px] leading-relaxed text-muted-foreground">
              {role === "OWNER" && "Owners can manage everything, including other owners and encryption key rotation."}
              {role === "ADMIN" && "Admins manage the organization, members, access policies, audit logs, tokens, and webhooks."}
              {role === "DEVELOPER" && "Developers can create projects and edit configuration in projects they belong to. Non-admins only see projects they're added to."}
              {role === "VIEWER" && "Viewers can read open environments in projects they belong to, but can never reveal secrets."}
            </p>
          </div>
          <div className="rounded-md border bg-muted/40 px-3 py-2 text-[11px] leading-relaxed text-muted-foreground">
            Invitations expire after 7 days. After inviting, add the new member to specific projects from each project&apos;s Members tab.
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" onClick={() => onOpenChange(false)}>Cancel</Button>
            <Button type="submit" loading={submitting}><Send /> Create invite link</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

export default function TeamPage() {
  const activeOrg = useActiveOrg();
  const { user } = useAuth();
  const queryClient = useQueryClient();
  const canManage = canManageOrg(activeOrg.role);
  const canGrantOwner = activeOrg.role === "OWNER";
  const [search, setSearch] = React.useState("");
  const [inviteOpen, setInviteOpen] = React.useState(false);
  const [createdInvite, setCreatedInvite] = React.useState<InvitationCreated | null>(null);
  const [removing, setRemoving] = React.useState<OrgMember | null>(null);
  const [busyId, setBusyId] = React.useState<string | null>(null);
  const [busyInviteId, setBusyInviteId] = React.useState<string | null>(null);

  const membersQuery = useQuery<{ items: OrgMember[] }>({
    queryKey: ["org-members", activeOrg.id],
    queryFn: () => apiFetch<{ items: OrgMember[] }>(`/organizations/${activeOrg.id}/members`),
  });
  const invitationsQuery = useQuery<{ items: InvitationView[] }>({
    queryKey: ["invitations", activeOrg.id],
    queryFn: () => apiFetch<{ items: InvitationView[] }>(`/organizations/${activeOrg.id}/invitations`),
    enabled: canManage,
  });

  async function invalidateAll() {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ["org-members", activeOrg.id] }),
      queryClient.invalidateQueries({ queryKey: ["invitations", activeOrg.id] }),
      queryClient.invalidateQueries({ queryKey: ["organization", activeOrg.id] }),
      queryClient.invalidateQueries({ queryKey: ["project-members"] }),
      queryClient.invalidateQueries({ queryKey: ["project"] }),
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] }),
    ]);
  }

  async function changeRole(member: OrgMember, role: OrgRole) {
    if (role === member.role) return;
    setBusyId(member.userId);
    try {
      await apiFetch<OrgMember>(`/organizations/${activeOrg.id}/members/${member.userId}`, { method: "PATCH", body: { role } });
      await invalidateAll();
      toast.success(`${member.name} is now ${titleCase(role)}`);
    } catch (error) {
      toast.error(errorMessage(error));
      await invalidateAll();
    } finally {
      setBusyId(null);
    }
  }

  async function removeMember() {
    if (!removing) return;
    setBusyId(removing.userId);
    try {
      await apiFetch<void>(`/organizations/${activeOrg.id}/members/${removing.userId}`, { method: "DELETE" });
      toast.success(`${removing.name} removed from the organization`);
      setRemoving(null);
      await invalidateAll();
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  async function cancelInvitation(invite: InvitationView) {
    setBusyInviteId(invite.id);
    try {
      await apiFetch<void>(`/organizations/${activeOrg.id}/invitations/${invite.id}`, { method: "DELETE" });
      await queryClient.invalidateQueries({ queryKey: ["invitations", activeOrg.id] });
      toast.success("Invitation cancelled");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyInviteId(null);
    }
  }

  const q = search.trim().toLowerCase();
  const members = (membersQuery.data?.items ?? []).filter((m) => !q || m.name.toLowerCase().includes(q) || m.email.toLowerCase().includes(q));

  return (
    <div>
      <PageHeader
        title="Team"
        description={`Manage who can access ${activeOrg.name}. Organization roles combine with project memberships and environment policies.`}
        actions={canManage ? <Button size="sm" onClick={() => setInviteOpen(true)}><UserPlus /> Invite member</Button> : undefined}
      />

      {createdInvite ? (
        <Card className="mb-5 border-primary/35 bg-primary/[0.04]">
          <CardContent className="p-4 sm:p-5">
            <div className="flex items-start gap-3">
              <span className="flex h-9 w-9 shrink-0 items-center justify-center rounded-lg bg-primary/15 text-primary"><MailPlus className="h-4 w-4" /></span>
              <div className="min-w-0 flex-1">
                <div className="flex flex-wrap items-center gap-2">
                  <h3 className="text-sm font-semibold">Invitation link ready for {createdInvite.email}</h3>
                  <Badge variant="orange">{titleCase(createdInvite.role)}</Badge>
                </div>
                <p className="mt-1 text-xs text-muted-foreground">
                  Copy and share this link over a trusted channel. It expires {formatRelative(createdInvite.expiresAt)} and is only displayed once — if you lose it, cancel the invitation and create a new one.
                </p>
                <div className="mt-3 flex flex-col gap-2 sm:flex-row sm:items-center">
                  <code className="min-w-0 flex-1 select-all break-all rounded-md border bg-background px-3 py-2 font-mono text-[11.5px]">{createdInvite.inviteUrl}</code>
                  <CopyButton value={createdInvite.inviteUrl} variant="default" size="default" label="Copy invite link" toastLabel="Invitation link copied" className="shrink-0" />
                </div>
              </div>
              <Button variant="ghost" size="icon-sm" onClick={() => setCreatedInvite(null)} aria-label="Dismiss invitation link">
                <X />
              </Button>
            </div>
          </CardContent>
        </Card>
      ) : null}

      <Card className="mb-5">
        <CardContent className="p-0">
          <div className="flex flex-col gap-2 border-b p-3 sm:flex-row sm:items-center">
            <div className="relative w-full max-w-xs">
              <Search className="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-muted-foreground" />
              <Input placeholder="Search members…" className="h-8 pl-8 text-xs" value={search} onChange={(e) => setSearch(e.target.value)} aria-label="Search team members" />
            </div>
            {membersQuery.data ? <span className="text-xs text-muted-foreground sm:ml-auto">{membersQuery.data.items.length} member{membersQuery.data.items.length === 1 ? "" : "s"}</span> : null}
          </div>
          {membersQuery.isLoading ? (
            <div className="space-y-3 p-5">{Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
          ) : membersQuery.isError ? (
            <ErrorState className="border-0" message={errorMessage(membersQuery.error)} onRetry={() => void membersQuery.refetch()} />
          ) : members.length === 0 ? (
            <EmptyState className="border-0" icon={<Users className="h-5 w-5" />} title="No members match your search" description="Try a different name or email address." />
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full min-w-[720px] text-sm">
                <thead>
                  <tr className="border-b text-left text-[11px] uppercase tracking-wider text-muted-foreground">
                    <th className="px-4 py-2.5 font-medium">Member</th>
                    <th className="px-4 py-2.5 font-medium">Organization role</th>
                    <th className="px-4 py-2.5 font-medium">MFA</th>
                    <th className="px-4 py-2.5 font-medium">Joined</th>
                    {canManage ? <th className="px-4 py-2.5 text-right font-medium">Actions</th> : null}
                  </tr>
                </thead>
                <tbody className="divide-y">
                  {members.map((member) => {
                    const isSelf = member.userId === user?.id;
                    const ownerLocked = member.role === "OWNER" && !canGrantOwner;
                    return (
                      <tr key={member.userId} className="hover:bg-accent/30">
                        <td className="px-4 py-3">
                          <div className="flex items-center gap-3">
                            <Avatar name={member.name} />
                            <div className="min-w-0">
                              <div className="flex items-center gap-1.5">
                                <span className="truncate text-[13px] font-medium">{member.name}</span>
                                {isSelf ? <Badge variant="neutral">You</Badge> : null}
                              </div>
                              <div className="truncate text-xs text-muted-foreground">{member.email}</div>
                            </div>
                          </div>
                        </td>
                        <td className="px-4 py-3">
                          {canManage && !ownerLocked ? (
                            <Select
                              aria-label={`Organization role for ${member.name}`}
                              className="h-8 w-[136px] text-xs"
                              value={member.role}
                              disabled={busyId === member.userId || (!canGrantOwner && member.role === "OWNER")}
                              onChange={(e) => void changeRole(member, e.target.value as OrgRole)}
                              options={[
                                ...(canGrantOwner ? [{ value: "OWNER", label: "Owner" }] : []),
                                { value: "ADMIN", label: "Admin" },
                                { value: "DEVELOPER", label: "Developer" },
                                { value: "VIEWER", label: "Viewer" },
                              ]}
                            />
                          ) : (
                            <OrgRoleBadge role={member.role} />
                          )}
                        </td>
                        <td className="px-4 py-3">
                          {member.mfaEnabled ? (
                            <Badge variant="success"><ShieldCheck /> Enabled</Badge>
                          ) : (
                            <Badge variant="outline">Off</Badge>
                          )}
                        </td>
                        <td className="whitespace-nowrap px-4 py-3 text-xs text-muted-foreground">{formatDate(member.joinedAt, false)}</td>
                        {canManage ? (
                          <td className="px-4 py-3 text-right">
                            {ownerLocked || isSelf ? (
                              <span className="text-[11px] text-muted-foreground">{ownerLocked ? "Owner only" : "Manage in settings"}</span>
                            ) : (
                              <Button variant="ghost" size="icon-sm" aria-label={`Remove ${member.name}`} onClick={() => setRemoving(member)} disabled={busyId === member.userId}>
                                <Trash2 className="text-muted-foreground hover:text-destructive" />
                              </Button>
                            )}
                          </td>
                        ) : null}
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>
          )}
        </CardContent>
      </Card>

      {canManage ? (
        <Card>
          <CardHeader className="flex-row items-start justify-between space-y-0">
            <div>
              <CardTitle>Pending invitations</CardTitle>
              <CardDescription>Unaccepted invitation links for {activeOrg.name}. Accepted invitations become members automatically.</CardDescription>
            </div>
            <Button variant="outline" size="sm" onClick={() => setInviteOpen(true)}><MailPlus /> Invite</Button>
          </CardHeader>
          <CardContent>
            {invitationsQuery.isLoading ? (
              <div className="space-y-3">{Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-12 w-full" />)}</div>
            ) : invitationsQuery.isError ? (
              <ErrorState message={errorMessage(invitationsQuery.error)} onRetry={() => void invitationsQuery.refetch()} />
            ) : !invitationsQuery.data || invitationsQuery.data.items.length === 0 ? (
              <p className="rounded-lg border border-dashed px-4 py-6 text-center text-sm text-muted-foreground">No pending invitations. Invite teammates to collaborate on projects.</p>
            ) : (
              <div className="divide-y">
                {invitationsQuery.data.items.map((invite) => (
                  <div key={invite.id} className="flex flex-wrap items-center gap-3 py-3 first:pt-0 last:pb-0">
                    <span className="flex h-8 w-8 items-center justify-center rounded-full bg-muted text-muted-foreground"><Clock className="h-3.5 w-3.5" /></span>
                    <div className="min-w-0 flex-1">
                      <div className="truncate text-[13px] font-medium">{invite.email}</div>
                      <div className="mt-0.5 flex flex-wrap items-center gap-2 text-[11px] text-muted-foreground">
                        <OrgRoleBadge role={invite.role} />
                        <span>{invite.expired ? "Expired" : `Expires ${formatRelative(invite.expiresAt)}`}</span>
                        <span>· Sent {formatRelative(invite.createdAt)}</span>
                      </div>
                    </div>
                    <Button variant="ghost" size="sm" className="text-xs" disabled={busyInviteId === invite.id} onClick={() => void cancelInvitation(invite)}>
                      <X /> Cancel
                    </Button>
                  </div>
                ))}
              </div>
            )}
          </CardContent>
        </Card>
      ) : null}

      {canManage ? <InviteDialog open={inviteOpen} onOpenChange={setInviteOpen} orgId={activeOrg.id} canGrantOwner={canGrantOwner} onCreated={(invite) => setCreatedInvite(invite)} /> : null}

      <AlertDialog open={!!removing} onOpenChange={(open) => !open && setRemoving(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Remove {removing?.name} from {activeOrg.name}?</AlertDialogTitle>
            <AlertDialogDescription>
              They immediately lose access to every project and environment in this organization. Their project memberships, explicit environment grants, and service tokens bound to this organization are revoked. This cannot be undone, but you can invite them again later.
            </AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive disabled={busyId === removing?.userId} onClick={(e) => { e.preventDefault(); void removeMember(); }}>
              <KeyRound className="h-4 w-4" /> Remove member
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </div>
  );
}
