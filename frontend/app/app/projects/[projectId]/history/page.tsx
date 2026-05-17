import { Suspense } from "react";
import { VersionHistoryView } from "@/features/history/history-view";
import { PageLoader } from "@/components/ui/feedback";

export default function HistoryPage() {
  return (
    <Suspense fallback={<PageLoader label="Loading version history" />}>
      <VersionHistoryView />
    </Suspense>
  );
}
