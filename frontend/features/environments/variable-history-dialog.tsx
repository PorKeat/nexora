"use client";

import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { History, Lock } from "lucide-react";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { EmptyState, ErrorState, Skeleton } from "@/components/ui/feedback";
import { apiFetch, errorMessage } from "@/lib/api";
import { formatDate, titleCase } from "@/lib/utils";
import type { VariableHistoryItem, VariableView } from "@/types/api";

export function VariableHistoryDialog({
  environmentId,
  variable,
  onOpenChange,
}: {
  environmentId: string;
  variable: VariableView | null;
  onOpenChange: (open: boolean) => void;
}) {
  const open = !!variable;
  const query = useQuery<{ items: VariableHistoryItem[] }>({
    queryKey: ["variable-history", environmentId, variable?.id],
    queryFn: () => apiFetch<{ items: VariableHistoryItem[] }>(`/environments/${environmentId}/variables/${variable?.id}/history`),
    enabled: open && !!variable,
  });

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="lg">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2"><History className="h-4 w-4 text-primary" /> Variable history</DialogTitle>
          <DialogDescription>
            Modification history for <span className="font-mono font-medium text-foreground">{variable?.key}</span>. Secret values are never shown here.
          </DialogDescription>
        </DialogHeader>
        {query.isLoading ? (
          <div className="space-y-3">{Array.from({ length: 3 }).map((_, i) => <Skeleton key={i} className="h-20 w-full" />)}</div>
        ) : query.isError ? (
          <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        ) : !query.data || query.data.items.length === 0 ? (
          <EmptyState icon={<History className="h-5 w-5" />} title="No history recorded" description="Changes to this variable will appear here after the next update." />
        ) : (
          <ol className="relative space-y-3 border-l border-border pl-4">
            {query.data.items.map((item) => {
              const opVariant = item.operation === "CREATED" ? "success" : item.operation === "DELETED" ? "danger" : "orange";
              return (
                <li key={item.id} className="relative rounded-lg border bg-background/60 p-3.5">
                  <span className="absolute -left-[21px] top-4 h-2.5 w-2.5 rounded-full border-2 border-background bg-primary" aria-hidden />
                  <div className="flex flex-wrap items-center gap-2">
                    <Badge variant={opVariant}>{titleCase(item.operation)}</Badge>
                    <Badge variant="outline" className="font-mono">v{item.version}</Badge>
                    {item.oldMasked || item.newMasked ? <Badge variant="warning"><Lock /> Secret</Badge> : null}
                    {item.secretRotated ? <Badge variant="warning">Rotated</Badge> : null}
                    <span className="ml-auto text-[11px] text-muted-foreground">{formatDate(item.createdAt)}</span>
                  </div>
                  <p className="mt-2 text-[13px] font-medium">{item.message || "Changed"}</p>
                  <div className="mt-2 space-y-1 text-xs">
                    {item.changedFields.length > 0 ? (
                      <p className="text-muted-foreground">Fields: {item.changedFields.map(titleCase).join(", ")}</p>
                    ) : null}
                    {item.operation !== "CREATED" ? (
                      <p className="font-mono text-[11.5px] text-muted-foreground">
                        from: {item.oldMasked ? "••••••••" : item.oldValue === undefined ? "—" : item.oldValue === "" ? "(empty)" : item.oldValue}
                      </p>
                    ) : null}
                    {item.operation !== "DELETED" ? (
                      <p className="font-mono text-[11.5px] text-muted-foreground">
                        to: {item.newMasked ? "••••••••" : item.newValue === undefined ? "—" : item.newValue === "" ? "(empty)" : item.newValue}
                      </p>
                    ) : null}
                  </div>
                  <p className="mt-2 text-[11px] text-muted-foreground">by {item.actor?.name ?? "System"}</p>
                </li>
              );
            })}
          </ol>
        )}
        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>Close</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
