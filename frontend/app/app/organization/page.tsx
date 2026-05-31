"use client";

import * as React from "react";
import Link from "next/link";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Building2, Clock, ExternalLink, KeyRound, Lock, Save, ShieldCheck, Users } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ErrorState, Skeleton } from "@/components/ui/feedback";
import { OrgRoleBadge } from "@/components/domain";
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

  return (
    <div>
      <PageHeader
        eyebrow="Settings"
        title="Organization"
        description="General information and session policy for this organization. Personal preferences live under Personal settings."
        actions={<OrgRoleBadge role={activeOrg.role} />}
      />

      {query.isLoading ? (
        <div className="space-y-4">
          <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">{Array.from({ length: 4 }).map((_, i) => <Skeleton key={i} className="h-24 rounded-lg" />)}</div>
          <Skeleton className="h-64 rounded-lg" />
        </div>
      ) : query.isError || !org ? (
        <ErrorState title="Could not load organization" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : (
        <div className="grid gap-5 lg:grid-cols-[1.4fr_0.6fr]">
          <div className="space-y-5">
            <div className="grid grid-cols-2 gap-3 sm:grid-cols-4">
              {[
                { label: "Members", value: org.memberCount, icon: Users },
                { label: "Projects", value: org.projectCount, icon: Building2 },
                { label: "Environments", value: org.environmentCount, icon: Lock },
                { label: "Variables", value: org.variableCount, icon: KeyRound },
              ].map((stat) => (
                <div key={stat.label} className="rounded-lg border bg-card px-4 py-3.5 shadow-soft">
                  <div className="flex items-center gap-1.5 text-[11px] text-muted-foreground"><stat.icon className="h-3 w-3" /> {stat.label}</div>
                  <div className="mt-1.5 text-xl font-semibold tabular-nums">{stat.value}</div>
                </div>
              ))}
            </div>

            <Card>
              <CardHeader>
                <CardTitle>General settings</CardTitle>
                <CardDescription>{canManage ? "Only organization owners and admins can change these settings." : "These settings can only be changed by organization owners and admins."}</CardDescription>
              </CardHeader>
              <CardContent>
                <form onSubmit={handleSubmit(save)} className="space-y-5">
                  <div className="grid gap-4 sm:grid-cols-2">
                    <div className="space-y-1.5">
                      <Label htmlFor="org-name">Organization name</Label>
                      <Input id="org-name" disabled={!canManage} aria-invalid={!!errors.name} {...register("name")} />
                      {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="org-slug">Slug</Label>
                      <Input id="org-slug" value={org.slug} disabled readOnly className="font-mono text-[13px]" />
                    </div>
                    <div className="space-y-1.5">
                      <Label htmlFor="org-session">Session duration (hours)</Label>
                      <Input id="org-session" type="number" min={1} max={720} disabled={!canManage} aria-invalid={!!errors.sessionDurationHours} {...register("sessionDurationHours")} />
                      {errors.sessionDurationHours ? <p className="text-xs text-destructive">{errors.sessionDurationHours.message}</p> : <p className="text-[11px] text-muted-foreground">1–720 hours. New sign-ins use the shortest duration among a user&apos;s organizations. Existing sessions are not shortened.</p>}
                    </div>
                    <div className="space-y-1.5">
                      <Label>Organization ID</Label>
                      <Input value={org.id} disabled readOnly className="font-mono text-[11px]" />
                    </div>
                  </div>
                  {canManage ? (
                    <div className="flex items-center justify-between gap-3">
                      <p className="text-[11px] text-muted-foreground">Created {formatDate(org.createdAt)}</p>
                      <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}><Save /> Save settings</Button>
                    </div>
                  ) : null}
                </form>
              </CardContent>
            </Card>
          </div>

          <div className="space-y-4">
            <Card>
              <CardHeader>
                <CardTitle className="text-sm">Authentication</CardTitle>
                <CardDescription className="text-xs">Built-in authentication is active for this deployment.</CardDescription>
              </CardHeader>
              <CardContent className="space-y-3 text-xs text-muted-foreground">
                <div className="flex items-center justify-between"><span>Password + opaque sessions</span><Badge variant="success">Enabled</Badge></div>
                <div className="flex items-center justify-between"><span>TOTP multi-factor auth</span><Badge variant="neutral">Per user</Badge></div>
                <div className="flex items-center justify-between"><span>OIDC / Keycloak SSO</span><Badge variant="outline">Future adapter</Badge></div>
                <p className="pt-1 leading-relaxed">External identity providers are an optional extension seam. Nexora never requires Keycloak or another identity service to run.</p>
                <Button asChild variant="outline" size="sm" className="w-full"><Link href="/app/settings">Personal security &amp; MFA <ExternalLink /></Link></Button>
              </CardContent>
            </Card>

            <Card>
              <CardHeader>
                <CardTitle className="text-sm">Encryption &amp; access</CardTitle>
                <CardDescription className="text-xs">Organization-scoped encryption keys and policies.</CardDescription>
              </CardHeader>
              <CardContent className="space-y-2">
                <Button asChild variant="outline" size="sm" className="w-full justify-between"><Link href="/app/access">Access control <ShieldCheck /></Link></Button>
                {canManage ? <Button asChild variant="outline" size="sm" className="w-full justify-between"><Link href="/app/security">Security &amp; key management <Lock /></Link></Button> : null}
                <Button asChild variant="outline" size="sm" className="w-full justify-between"><Link href="/app/team">Team members <Users /></Link></Button>
              </CardContent>
            </Card>

            <div className="flex items-start gap-2 rounded-lg border bg-muted/30 px-3.5 py-3 text-[11px] leading-relaxed text-muted-foreground">
              <Clock className="mt-0.5 h-3.5 w-3.5 shrink-0" />
              Session policy changes apply to new sign-ins. Security-sensitive organization actions are recorded in the audit log.
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
