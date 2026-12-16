"use client";

import * as React from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Building2, Clock, Save } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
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
  sessionDurationHours: z.coerce.number().int("Use a whole number of hours").min(1, "Minimum 1 hour").max(720, "Maximum 720 hours"),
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
    <div className="mx-auto max-w-3xl">
      <PageHeader title="Organization" description="General settings and session policy." actions={<OrgRoleBadge role={activeOrg.role} />} />

      {query.isLoading ? (
        <div className="space-y-4">
          <Skeleton className="h-12 rounded-lg" />
          <Skeleton className="h-80 rounded-lg" />
        </div>
      ) : query.isError || !org ? (
        <ErrorState title="Could not load organization" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
      ) : (
        <div className="space-y-4">
          <div className="flex flex-wrap items-center gap-x-5 gap-y-1 rounded-lg border bg-card px-4 py-3 text-xs text-muted-foreground">
            <span><span className="font-semibold text-foreground">{org.memberCount}</span> members</span>
            <span><span className="font-semibold text-foreground">{org.projectCount}</span> projects</span>
            <span><span className="font-semibold text-foreground">{org.environmentCount}</span> environments</span>
            <span><span className="font-semibold text-foreground">{org.variableCount}</span> variables</span>
          </div>

          <Card>
            <CardHeader className="border-b">
              <CardTitle className="flex items-center gap-2"><Building2 className="h-4 w-4 text-primary" /> General</CardTitle>
              <CardDescription>{canManage ? "Update organization details and session policy." : "Only owners and admins can edit these settings."}</CardDescription>
            </CardHeader>
            <CardContent className="p-4 sm:p-5">
              <form noValidate onSubmit={handleSubmit(save)} className="space-y-5">
                <div className="grid gap-4 sm:grid-cols-2">
                  <div className="space-y-1.5">
                    <Label htmlFor="org-name">Organization name</Label>
                    <Input id="org-name" disabled={!canManage} aria-invalid={!!errors.name} {...register("name")} />
                    {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="org-slug">Slug</Label>
                    <Input id="org-slug" value={org.slug} disabled readOnly className="bg-muted/30 font-mono text-[13px]" />
                  </div>
                  <div className="space-y-1.5">
                    <Label htmlFor="org-session">Session duration (hours)</Label>
                    <Input id="org-session" type="number" min={1} max={720} disabled={!canManage} aria-invalid={!!errors.sessionDurationHours} {...register("sessionDurationHours")} />
                    {errors.sessionDurationHours ? (
                      <p className="text-xs text-destructive">{errors.sessionDurationHours.message}</p>
                    ) : (
                      <p className="text-[11px] text-muted-foreground">1–720 hours · applies to new sign-ins.</p>
                    )}
                  </div>
                  <div className="space-y-1.5">
                    <Label>Organization ID</Label>
                    <Input value={org.id} disabled readOnly className="bg-muted/30 font-mono text-[11px]" />
                  </div>
                </div>

                {canManage ? (
                  <div className="flex items-center justify-between gap-3 border-t pt-4">
                    <p className="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground">
                      <Clock className="h-3 w-3" /> Created {formatDate(org.createdAt)}
                    </p>
                    <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}>
                      <Save /> Save settings
                    </Button>
                  </div>
                ) : null}
              </form>
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  );
}
