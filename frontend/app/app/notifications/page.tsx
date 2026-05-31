"use client";

import * as React from "react";
import { useRouter } from "next/navigation";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { AlertTriangle, ArrowUpRight, Bell, BellOff, Check, CheckCheck, Download, Eye, RefreshCw } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { apiFetch, errorMessage } from "@/lib/api";
import { cn, formatDate, formatRelative, pluralize } from "@/lib/utils";
import type { NotificationPage, NotificationView } from "@/types/api";

function NotificationIcon({ type }: { type: string }) {
  const Icon = type === "SECRET_REVEALED" ? Eye : type === "SECRETS_EXPORTED" ? Download : type === "ENVIRONMENT_UPDATED" ? RefreshCw : type.includes("WEBHOOK") ? AlertTriangle : type === "ROLE_CHANGED" || type.includes("ACCESS") ? Bell : Bell;
  const tone = type === "SECRET_REVEALED" || type === "SECRETS_EXPORTED" ? "bg-amber-500/10 text-amber-600 dark:text-amber-400" : type.includes("WEBHOOK") ? "bg-destructive/10 text-destructive" : type === "ENVIRONMENT_UPDATED" ? "bg-primary/10 text-primary" : "bg-sky-500/10 text-sky-600 dark:text-sky-400";
  return <span className={cn("flex h-9 w-9 shrink-0 items-center justify-center rounded-lg", tone)}><Icon className="h-4 w-4" /></span>;
}

export default function NotificationsPage() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [unreadOnly, setUnreadOnly] = React.useState(false);
  const [page, setPage] = React.useState(0);
  const [busyId, setBusyId] = React.useState<string | null>(null);
  const [markingAll, setMarkingAll] = React.useState(false);
  const size = 20;

  const query = useQuery<NotificationPage>({
    queryKey: ["notifications", unreadOnly, page],
    queryFn: () => apiFetch<NotificationPage>(`/notifications?unreadOnly=${unreadOnly}&page=${page}&size=${size}`),
  });

  async function refreshCaches() {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: ["notifications"] }),
      queryClient.invalidateQueries({ queryKey: ["notifications-unread"] }),
    ]);
  }

  async function markRead(notification: NotificationView, navigate = false) {
    if (notification.read && !navigate) return;
    setBusyId(notification.id);
    try {
      if (!notification.read) {
        await apiFetch<void>(`/notifications/${notification.id}/read`, { method: "POST" });
        await refreshCaches();
      }
      if (navigate && notification.link) router.push(notification.link);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusyId(null);
    }
  }

  async function markAllRead() {
    setMarkingAll(true);
    try {
      const result = await apiFetch<{ updated: number }>("/notifications/read-all", { method: "POST" });
      await refreshCaches();
      toast.success(result.updated > 0 ? `${pluralize(result.updated, "notification")} marked as read` : "Everything is already read");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setMarkingAll(false);
    }
  }

  const data = query.data;

  return (
    <div>
      <PageHeader
        title="Notifications"
        description="In-app alerts for configuration changes, secret reveals, exports, webhook failures, and access updates. Notifications never contain secret values."
        actions={
          <>
            <Button variant="outline" size="sm" onClick={() => void query.refetch()} disabled={query.isFetching}><RefreshCw className={query.isFetching ? "animate-spin" : ""} /> Refresh</Button>
            <Button size="sm" variant="outline" onClick={() => void markAllRead()} disabled={markingAll || !data || data.unreadCount === 0} loading={markingAll}>
              <CheckCheck /> Mark all read
            </Button>
          </>
        }
      />

      <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
        <div className="inline-flex rounded-lg border bg-muted/50 p-0.5" role="tablist" aria-label="Filter notifications">
          <button
            type="button"
            role="tab"
            aria-selected={!unreadOnly}
            onClick={() => { setUnreadOnly(false); setPage(0); }}
            className={cn("rounded-md px-3 py-1.5 text-xs font-medium transition-colors", !unreadOnly ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground")}
          >
            All
          </button>
          <button
            type="button"
            role="tab"
            aria-selected={unreadOnly}
            onClick={() => { setUnreadOnly(true); setPage(0); }}
            className={cn("inline-flex items-center gap-1.5 rounded-md px-3 py-1.5 text-xs font-medium transition-colors", unreadOnly ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground")}
          >
            Unread
            {data && data.unreadCount > 0 ? <span className="rounded-full bg-primary px-1.5 text-[10px] font-semibold text-primary-foreground">{data.unreadCount > 99 ? "99+" : data.unreadCount}</span> : null}
          </button>
        </div>
        {data ? <span className="text-xs text-muted-foreground">{data.total} notification{data.total === 1 ? "" : "s"}</span> : null}
      </div>

      <Card>
        <CardContent className="p-0">
          {query.isLoading ? (
            <div className="space-y-4 p-5">{Array.from({ length: 5 }).map((_, i) => <Skeleton key={i} className="h-16 w-full" />)}</div>
          ) : query.isError ? (
            <ErrorState className="border-0" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : !data || data.items.length === 0 ? (
            <EmptyState
              className="border-0"
              icon={unreadOnly ? <CheckCheck className="h-5 w-5" /> : <BellOff className="h-5 w-5" />}
              title={unreadOnly ? "You're all caught up" : "No notifications yet"}
              description={unreadOnly ? "There are no unread notifications." : "When teammates reveal secrets, push changes, or a webhook fails, alerts will appear here."}
              action={unreadOnly ? <Button variant="outline" size="sm" onClick={() => { setUnreadOnly(false); setPage(0); }}>View all notifications</Button> : undefined}
            />
          ) : (
            <div className="divide-y">
              {data.items.map((notification) => (
                <div key={notification.id} className={cn("flex flex-col gap-3 px-4 py-4 transition-colors sm:flex-row sm:items-start sm:px-5", !notification.read ? "bg-primary/[0.035]" : "hover:bg-accent/25")}>
                  <NotificationIcon type={notification.type} />
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      {!notification.read ? <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-primary" aria-label="Unread" /> : null}
                      <h3 className={cn("text-[13.5px]", notification.read ? "font-medium" : "font-semibold")}>{notification.title}</h3>
                      <span className="text-[11px] text-muted-foreground" title={formatDate(notification.createdAt)}>{formatRelative(notification.createdAt)}</span>
                    </div>
                    <p className="mt-1 text-[13px] leading-relaxed text-muted-foreground">{notification.body}</p>
                  </div>
                  <div className="flex shrink-0 items-center gap-1.5 sm:pl-3">
                    {!notification.read ? (
                      <Button variant="ghost" size="sm" className="h-8 text-xs text-muted-foreground" onClick={() => void markRead(notification)} disabled={busyId === notification.id} title="Mark as read">
                        <Check /> Mark read
                      </Button>
                    ) : null}
                    {notification.link ? (
                      <Button variant="outline" size="sm" className="h-8 text-xs" onClick={() => void markRead(notification, true)} disabled={busyId === notification.id}>
                        Open <ArrowUpRight />
                      </Button>
                    ) : null}
                  </div>
                </div>
              ))}
            </div>
          )}
          {data && data.totalPages > 1 ? (
            <div className="flex items-center justify-between border-t px-4 py-3 text-xs text-muted-foreground sm:px-5">
              <span>Page {data.page + 1} of {data.totalPages}</span>
              <div className="flex gap-2">
                <Button variant="outline" size="sm" className="h-7" disabled={page === 0} onClick={() => setPage((p) => Math.max(0, p - 1))}>Previous</Button>
                <Button variant="outline" size="sm" className="h-7" disabled={page + 1 >= data.totalPages} onClick={() => setPage((p) => p + 1)}>Next</Button>
              </div>
            </div>
          ) : null}
        </CardContent>
      </Card>
    </div>
  );
}
