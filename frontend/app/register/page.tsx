import { Suspense } from "react";
import type { Metadata } from "next";
import { RegisterForm } from "@/features/auth/register-form";
import { PageLoader } from "@/components/ui/feedback";

export const metadata: Metadata = { title: "Create account" };

export default function RegisterPage() {
  return (
    <Suspense fallback={<PageLoader label="Preparing sign up" />}>
      <RegisterForm />
    </Suspense>
  );
}
