"use client";

import * as React from "react";
import Link from "next/link";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowUpRight, Building2, Clock, ExternalLink, FolderKanban, KeyRound, Layers, Lock, Save, ShieldCheck, Users } from "lucide-react";
import { toast } from "sonner";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ErrorState, Skeleton } from "@/components/ui/feedback";
import { OrgRoleBadge } from "@/components/domain";
import { SettingsCard, SettingsCardHeader, SettingsHero, SettingsIconTile, SettingsStat } from "@/components/layout/settings-shell";
import { apiFetch, errorMessage } from "@/lib/api";
import { useActiveOrg, useAuth } from "@/lib/auth";
import { formatDate } from "@/lib/utils";
import type { OrganizationDetail } from "@/types/api";

const schema = z.object({
  name: z.string().trim().min(2, "Use at least 2 characters").max(80, "Use 80 characters or fewer"),
  sessionDurationHours: z.coerce.number().int("Use a whole number of hours").min(1, "Minimum 1 hour").max(720, "Maximum 720 hours (30 days)"),
});
type FormValues = z.infer<typeof schema>;

export default function OrganizationPage() {
  const activeOrg = useActiveOrg();
  const { refresh } = useAuth();
  const queryClient = useQueryClient();
  const query = useQuery<OrganizationDetail>({
    queryKey: ["organization", activeOrg.id],
    queryFn: () => apiFetch<OrganizationDetail>(`/organizations/${activeOrg.id}`),
  });
  const org = query.data;
  const canManage = org?.canManage ?? false;
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting, isDirty },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { name: activeOrg.name, sessionDurationHours: 168 },
  });

  React.useEffect(() => {
    if (org) reset({ name: org.name, sessionDurationHours: org.sessionDurationHours });
  }, [org, reset]);

  async function save(values: FormValues) {
    try {
      const updated = await apiFetch<OrganizationDetail>(`/organizations/${activeOrg.id}`, {
        method: "PATCH",
        body: { name: values.name, sessionDurationHours: values.sessionDurationHours },
      });
      queryClient.setQueryData(["organization", activeOrg.id], updated);
      reset({ name: updated.name, sessionDurationHours: updated.sessionDurationHours });
      await refresh();
      queryClient.invalidateQueries({ queryKey: ["dashboard", activeOrg.id] });
      toast.success("Organization settings updated");
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  const shortcuts = [
    {
      href: "/app/access",
      title: "Access control",
      description: "Effective access across projects",
      icon: ShieldCheck,
      tone: "sky" as const,
    },
    ...(canManage
      ? [
          {
            href: "/app/security",
            title: "Security & keys",
            description: "Encryption keys and reveal policies",
            icon: Lock,
            tone: "primary" as const,
          },
        ]
      : []),
    {
      href: "/app/team",
      title: "Team members",
      description: "Invite people and assign roles",
      icon: Users,
      tone: "violet" as const,
    },
  ];

  return (
    <div>
      <SettingsHero
        active="organization"
        icon={Building2}
        title="Organization"
        description="Shape your workspace identity and session policy. These settings apply to everyone in this organization."
        meta={org ? <Badge variant="outline" className="font-mono text-[10px]">{org.slug}</Badge> : undefined}
        actions={<OrgRoleBadge role={activeOrg.role} />}
      />

      {query.isLoading ? (
        <div className="space-y-5">
          <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
            {Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-[106px] rounded-xl" />)}
          </div>
          <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_340px]">
            <Skeleton className="h-[420px] rounded-2xl" />
            <div className="space-y-4">
              <Skeleton className="h-64 rounded-2xl" />
              <Skeleton className="h-56 rounded-2xl" />
            </div>
          </div>
        </div>
      ) : query.isError || !org ? (
        <ErrorState title="Could not load organization" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : (
        <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_340px]">
          <div className="space-y-5">
            <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
              <SettingsStat label="Members" value={org.memberCount} hint="People in this workspace" icon={Users} tone="sky" />
              <SettingsStat label="Projects" value={org.projectCount} hint="Active and archived" icon={FolderKanban} tone="primary" />
              <SettingsStat label="Environments" value={org.environmentCount} hint="Across all projects" icon={Layers} tone="violet" />
              <SettingsStat label="Variables" value={org.variableCount} hint={org.secretCount > 0 ? `${org.secretCount} stored as secrets` : "No secret values stored"} icon={KeyRound} tone="emerald" />
            </div>

            <SettingsCard>
              <SettingsCardHeader
                icon={Building2}
                title="General settings"
                description={canManage ? "Update how this organization is identified and how long new sessions last." : "Only organization owners and admins can change these settings."}
                action={
                  canManage ? (
                    <Badge variant={isDirty ? "warning" : "outline"}>{isDirty ? "Unsaved changes" : "Editable"}</Badge>
                  ) : (
                    <Badge variant="outline">Read only</Badge>
                  )
                }
              />
              <form onSubmit={handleSubmit(save)}>
                <div className="space-y-6 p-5">
                  <section className="space-y-4">
                    <div className="flex items-center gap-2 text-[11px] font-medium text-muted-foreground">
                      <Building2 className="h-3.5 w-3.5 text-primary/80" /> Identity
                    </div>
                    <div className="grid gap-4 sm:grid-cols-2">
                      <div className="space-y-1.5">
                        <Label htmlFor="org-name">Organization name</Label>
                        <Input id="org-name" disabled={!canManage} aria-invalid={!!errors.name} {...register("name")} />
                        {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
                      </div>
                      <div className="space-y-1.5">
                        <Label htmlFor="org-slug">Slug</Label>
                        <Input id="org-slug" value={org.slug} disabled readOnly className="bg-muted/30 font-mono text-[13px]" />
                        <p className="text-[11px] text-muted-foreground">Used in URLs and CLI project references. Contact support to change it.</p>
                      </div>
                    </div>
                  </section>

                  <div className="h-px bg-border/60" />

                  <section className="space-y-4">
                    <div className="flex items-center gap-2 text-[11px] font-medium text-muted-foreground">
                      <Clock className="h-3.5 w-3.5 text-primary/80" /> Session policy
                    </div>
                    <div className="grid gap-4 sm:grid-cols-2">
                      <div className="space-y-1.5">
                        <Label htmlFor="org-session">Session duration (hours)</Label>
                        <Input id="org-session" type="number" min={1} max={720} disabled={!canManage} aria-invalid={!!errors.sessionDurationHours} {...register("sessionDurationHours")} />
                        {errors.sessionDurationHours ? (
                          <p className="text-xs text-destructive">{errors.sessionDurationHours.message}</p>
                        ) : (
                          <p className="text-[11px] leading-relaxed text-muted-foreground">1–720 hours. New sign-ins use the shortest duration among a user&apos;s organizations. Existing sessions are not shortened.</p>
                        )}
                      </div>
                      <div className="space-y-1.5">
                        <Label>Organization ID</Label>
                        <Input value={org.id} disabled readOnly className="bg-muted/30 font-mono text-[11px]" />
                        <p className="text-[11px] text-muted-foreground">Stable identifier for APIs, webhooks, and audit records.</p>
                      </div>
                    </div>
                  </section>
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-border/60 bg-muted/20 px-5 py-3.5">
                  <p className="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground">
                    <Clock className="h-3 w-3" /> Created {formatDate(org.createdAt)}
                  </p>
                  {canManage ? (
                    <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}>
                      <Save /> Save settings
                    </Button>
                  ) : null}
                </div>
              </form>
            </SettingsCard>
          </div>

          <aside className="space-y-4">
            <SettingsCard>
              <SettingsCardHeader
                icon={ShieldCheck}
                tone="emerald"
                title="Authentication"
                description="Sign-in methods available to members."
              />
              <div className="space-y-1.5 p-4">
                {[
                  { label: "Password + opaque sessions", detail: "Built-in local accounts", badge: <Badge variant="success">Enabled</Badge> },
                  { label: "TOTP multi-factor auth", detail: "Authenticator app per user", badge: <Badge variant="neutral">Per user</Badge> },
                  { label: "OIDC / Keycloak SSO", detail: "Optional extension seam", badge: <Badge variant="outline">Future adapter</Badge> },
                ].map((row) => (
                  <div key={row.label} className="flex items-center justify-between gap-3 rounded-lg border border-transparent px-2 py-2 transition-colors hover:border-border/60 hover:bg-accent/30">
                    <div className="min-w-0">
                      <div className="text-xs font-medium">{row.label}</div>
                      <div className="mt-0.5 text-[11px] text-muted-foreground">{row.detail}</div>
                    </div>
                    {row.badge}
                  </div>
                ))}
                <p className="px-2 pt-2 text-[11px] leading-relaxed text-muted-foreground">
                  External identity providers are optional. Nexora never requires Keycloak or another identity service to run.
                </p>
                <Button asChild variant="outline" size="sm" className="mt-2 w-full justify-between">
                  <Link href="/app/settings">Personal security &amp; MFA <ExternalLink /></Link>
                </Button>
              </div>
            </SettingsCard>

            <SettingsCard>
              <SettingsCardHeader icon={Layers} tone="violet" title="Workspace shortcuts" description="Jump to related controls." />
              <div className="space-y-1 p-3">
                {shortcuts.map((item) => (
                  <Link
                    key={item.href}
                    href={item.href}
                    className="group flex items-center gap-3 rounded-xl border border-transparent px-2.5 py-2.5 transition-colors hover:border-border/70 hover:bg-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  >
                    <SettingsIconTile icon={item.icon} tone={item.tone} className="h-8 w-8 rounded-lg" />
                    <span className="min-w-0 flex-1">
                      <span className="block text-[12.5px] font-medium">{item.title}</span>
                      <span className="mt-0.5 block text-[11px] leading-snug text-muted-foreground">{item.description}</span>
                    </span>
                    <ArrowUpRight className="h-3.5 w-3.5 shrink-0 text-muted-foreground/60 transition-all group-hover:-translate-y-0.5 group-hover:translate-x-0.5 group-hover:text-primary" />
                  </Link>
                ))}
              </div>
            </SettingsCard>

            <div className="relative overflow-hidden rounded-2xl border border-primary/20 bg-gradient-to-br from-primary/[0.09] via-card to-card p-4">
              <div aria-hidden className="pointer-events-none absolute -right-8 -top-10 h-28 w-28 rounded-full bg-primary/15 blur-2xl" />
              <div className="relative flex items-start gap-3">
                <SettingsIconTile icon={Clock} className="h-8 w-8 rounded-lg" />
                <div>
                  <p className="text-xs font-medium text-foreground">Session policy tip</p>
                  <p className="mt-1 text-[11px] leading-relaxed text-muted-foreground">
                    Changes apply to new sign-ins only. Existing sessions keep their original expiry, and security-sensitive organization actions are written to the audit log.
                  </p>
                </div>
              </div>
            </div>
          </aside>
        </div>
      )}
    </div>
  );
}
