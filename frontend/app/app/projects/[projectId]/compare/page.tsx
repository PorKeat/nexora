import { Suspense } from "react";
import { EnvironmentCompareView } from "@/features/compare/compare-view";
import { PageLoader } from "@/components/ui/feedback";

export default function ComparePage() {
  return (
    <Suspense fallback={<PageLoader label="Loading comparison" />}>
      <EnvironmentCompareView />
    </Suspense>
  );
}
