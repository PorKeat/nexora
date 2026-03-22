import { Suspense } from "react";
import type { Metadata } from "next";
import { ResetPasswordForm } from "@/features/auth/reset-password-form";
import { PageLoader } from "@/components/ui/feedback";

export const metadata: Metadata = { title: "Choose a new password" };

export default function ResetPasswordPage() {
  return (
    <Suspense fallback={<PageLoader label="Preparing password reset" />}>
      <ResetPasswordForm />
    </Suspense>
  );
}
