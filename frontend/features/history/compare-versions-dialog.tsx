"use client";

import * as React from "react";
import { useQuery } from "@tanstack/react-query";
import { GitCompareArrows, Lock } from "lucide-react";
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
import { Label } from "@/components/ui/label";
import { Select } from "@/components/ui/select";
import { ErrorState, Skeleton } from "@/components/ui/feedback";
import { apiFetch, errorMessage } from "@/lib/api";
import { cn, truncate } from "@/lib/utils";
import type { VersionCompareEntry, VersionCompareView, VersionSummary } from "@/types/api";

function statusBadge(status: VersionCompareEntry["status"]) {
  switch (status) {
    case "SAME":
      return <Badge variant="neutral">Same</Badge>;
    case "CHANGED":
      return <Badge variant="orange">Changed</Badge>;
    case "ADDED":
      return <Badge variant="success">Added</Badge>;
    case "REMOVED":
      return <Badge variant="danger">Removed</Badge>;
  }
}

function CompareValue({ present, masked, value }: { present: boolean; masked: boolean; value?: string }) {
  if (!present) return <span className="text-muted-foreground/50">—</span>;
  if (masked) {
    return (
      <span className="inline-flex items-center gap-1.5 font-mono text-[11.5px] text-muted-foreground">
        <Lock className="h-3 w-3" /> ••••••••
      </span>
    );
  }
  const display = value ?? "";
  return (
    <span className="block max-w-[230px] truncate font-mono text-[11.5px] text-foreground" title={display.length > 42 ? display : undefined}>
      {display === "" ? <span className="text-muted-foreground/60">(empty)</span> : display}
    </span>
  );
}

export function CompareVersionsDialog({
  open,
  onOpenChange,
  environmentId,
  environmentName,
  versions,
  initialFrom,
  initialTo,
}: {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  environmentId: string;
  environmentName: string;
  versions: VersionSummary[];
  initialFrom?: number;
  initialTo?: number;
}) {
  const sorted = React.useMemo(() => [...versions].sort((a, b) => a.version - b.version), [versions]);
  const [fromVersion, setFromVersion] = React.useState<number | null>(null);
  const [toVersion, setToVersion] = React.useState<number | null>(null);
  const [filter, setFilter] = React.useState<"all" | "changes">("all");

  React.useEffect(() => {
    if (!open || sorted.length === 0) return;
    const newest = sorted[sorted.length - 1]!;
    const nextTo = initialTo !== undefined && sorted.some((v) => v.version === initialTo) ? initialTo : newest.version;
    const nextFrom =
      initialFrom !== undefined && initialFrom !== nextTo && sorted.some((v) => v.version === initialFrom)
        ? initialFrom
        : sorted.filter((v) => v.version !== nextTo).at(-1)?.version ?? nextTo;
    setFromVersion(nextFrom);
    setToVersion(nextTo);
    setFilter("all");
    // Re-seed only when the dialog opens or its initial selection changes.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [open, initialFrom, initialTo]);

  const canCompare = open && !!environmentId && fromVersion !== null && toVersion !== null && fromVersion !== toVersion;

  const query = useQuery<VersionCompareView>({
    queryKey: ["version-compare", environmentId, fromVersion, toVersion],
    queryFn: () => apiFetch<VersionCompareView>(`/environments/${environmentId}/versions/compare?from=${fromVersion}&to=${toVersion}`),
    enabled: canCompare,
  });

  const options = sorted.map((version) => ({
    value: String(version.version),
    label: `v${version.version} — ${truncate(version.message || "Updated", 28)}`,
  }));

  const data = query.data;
  const entries = data ? data.entries.filter((entry) => filter === "all" || entry.changed) : [];

  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent size="xl">
        <DialogHeader>
          <DialogTitle className="flex items-center gap-2">
            <span className="flex h-7 w-7 items-center justify-center rounded-lg border border-primary/25 bg-primary/10 text-primary">
              <GitCompareArrows className="h-3.5 w-3.5" />
            </span>
            Compare versions
          </DialogTitle>
          <DialogDescription>Old vs new for {environmentName}. Secret values stay masked.</DialogDescription>
        </DialogHeader>

        <div className="grid gap-3 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="compare-from-version">Old version</Label>
            <Select
              id="compare-from-version"
              value={fromVersion !== null ? String(fromVersion) : ""}
              onValueChange={(value) => setFromVersion(Number(value))}
              options={options.map((option) => ({ ...option, disabled: toVersion !== null && option.value === String(toVersion) }))}
            />
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="compare-to-version">New version</Label>
            <Select
              id="compare-to-version"
              value={toVersion !== null ? String(toVersion) : ""}
              onValueChange={(value) => setToVersion(Number(value))}
              options={options.map((option) => ({ ...option, disabled: fromVersion !== null && option.value === String(fromVersion) }))}
            />
          </div>
        </div>

        {!canCompare ? null : query.isLoading ? (
          <div className="space-y-3">
            <Skeleton className="h-[66px] rounded-lg" />
            <Skeleton className="h-56 rounded-lg" />
          </div>
        ) : query.isError ? (
          <ErrorState className="border-0 py-8" message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        ) : data ? (
          <>
            <div className="grid grid-cols-2 divide-y rounded-lg border bg-card sm:grid-cols-5 sm:divide-x sm:divide-y-0">
              {[
                { label: "Total", value: data.summary.total, tone: "text-foreground" },
                { label: "Same", value: data.summary.same, tone: "text-foreground" },
                { label: "Changed", value: data.summary.changed, tone: data.summary.changed > 0 ? "text-primary" : "text-foreground" },
                { label: "Added", value: data.summary.added, tone: data.summary.added > 0 ? "text-success" : "text-foreground" },
                { label: "Removed", value: data.summary.removed, tone: data.summary.removed > 0 ? "text-destructive" : "text-foreground" },
              ].map((stat) => (
                <div key={stat.label} className="px-3.5 py-2.5">
                  <div className={cn("text-base font-semibold tabular-nums", stat.tone)}>{stat.value}</div>
                  <div className="mt-0.5 text-[10.5px] text-muted-foreground">{stat.label}</div>
                </div>
              ))}
            </div>

            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="inline-flex rounded-lg border bg-muted/50 p-0.5">
                {([
                  { value: "all", label: "All" },
                  { value: "changes", label: "Changes only" },
                ] as const).map((tab) => (
                  <button
                    key={tab.value}
                    type="button"
                    onClick={() => setFilter(tab.value)}
                    className={cn(
                      "rounded-md px-2.5 py-1 text-[11px] font-medium transition-colors",
                      filter === tab.value ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground",
                    )}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>
              <span className="font-mono text-[11px] text-muted-foreground">v{data.from.version} → v{data.to.version}</span>
            </div>

            <div className="overflow-hidden rounded-lg border">
              {entries.length === 0 ? (
                <p className="px-4 py-10 text-center text-xs text-muted-foreground">
                  {data.entries.length === 0 ? "Both versions are empty." : "No changes between these versions."}
                </p>
              ) : (
                <div className="max-h-[38vh] overflow-auto">
                  <table className="w-full min-w-[640px] text-xs">
                    <thead className="sticky top-0 z-10 bg-muted text-left text-[11px] text-muted-foreground">
                      <tr className="border-b">
                        <th className="px-4 py-2.5 font-medium">Variable</th>
                        <th className="px-3 py-2.5 font-medium">Old · v{data.from.version}</th>
                        <th className="px-3 py-2.5 font-medium">New · v{data.to.version}</th>
                        <th className="px-4 py-2.5 text-right font-medium">Status</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y">
                      {entries.map((entry) => (
                        <tr key={entry.key} className={cn(entry.status === "CHANGED" && "bg-primary/[0.025]")}>
                          <td className="px-4 py-2.5">
                            <div className="flex items-center gap-1.5">
                              <span className="font-mono text-[12px] font-medium">{entry.key}</span>
                              {entry.oldIsSecret || entry.newIsSecret ? <Lock className="h-3 w-3 text-primary" aria-label="Secret" /> : null}
                            </div>
                          </td>
                          <td className="px-3 py-2.5">
                            <CompareValue present={entry.status !== "ADDED"} masked={entry.oldMasked} value={entry.oldValue} />
                          </td>
                          <td className="px-3 py-2.5">
                            <CompareValue present={entry.status !== "REMOVED"} masked={entry.newMasked} value={entry.newValue} />
                          </td>
                          <td className="whitespace-nowrap px-4 py-2.5 text-right">{statusBadge(entry.status)}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </>
        ) : null}

        <DialogFooter>
          <Button variant="outline" onClick={() => onOpenChange(false)}>Close</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
