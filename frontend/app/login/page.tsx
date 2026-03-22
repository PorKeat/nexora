import { Suspense } from "react";
import type { Metadata } from "next";
import { LoginForm } from "@/features/auth/login-form";
import { PageLoader } from "@/components/ui/feedback";

export const metadata: Metadata = { title: "Sign in" };

export default function LoginPage() {
  return (
    <Suspense fallback={<PageLoader label="Preparing sign in" />}>
      <LoginForm />
    </Suspense>
  );
}
