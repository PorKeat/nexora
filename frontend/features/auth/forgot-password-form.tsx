"use client";

import * as React from "react";
import Link from "next/link";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { ArrowLeft, ArrowRight, MailCheck } from "lucide-react";
import { AuthError, AuthNotice, AuthShell } from "@/features/auth/auth-shell";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { apiFetch, errorMessage } from "@/lib/api";

const schema = z.object({ email: z.string().trim().email("Enter a valid email address") });
type FormValues = z.infer<typeof schema>;

export function ForgotPasswordForm() {
  const [sent, setSent] = React.useState(false);
  const [devResetUrl, setDevResetUrl] = React.useState<string | null>(null);
  const [formError, setFormError] = React.useState<string | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { email: "" } });

  async function onSubmit(values: FormValues) {
    setFormError(null);
    try {
      const result = await apiFetch<{ message: string; devResetUrl?: string }>("/auth/forgot-password", {
        method: "POST",
        body: values,
      });
      setDevResetUrl(result.devResetUrl ?? null);
      setSent(true);
    } catch (error) {
      setFormError(errorMessage(error));
    }
  }

  return (
    <AuthShell>
      <div className="mb-7">
        <h1 className="text-[26px] font-semibold leading-tight tracking-tight">Reset your password</h1>
        <p className="mt-1.5 text-sm text-muted-foreground">Enter your account email and we&apos;ll issue a single-use reset link.</p>
      </div>

      {sent ? (
        <div className="space-y-4">
          <div className="flex items-start gap-3 rounded-lg border border-success/25 bg-success/10 p-4">
            <MailCheck className="mt-0.5 h-5 w-5 shrink-0 text-success" />
            <div className="text-sm">
              <p className="font-medium">Check your email</p>
              <p className="mt-1 text-muted-foreground">
                If an account exists for that address, a password reset link has been issued. It expires in 30 minutes and can be used once.
              </p>
            </div>
          </div>
          {devResetUrl ? (
            <AuthNotice>
              <p className="font-medium">Development mode</p>
              <p className="mt-1 text-muted-foreground">Email delivery is not configured, so the reset link is shown here instead. Never enable this in production.</p>
              <Button asChild size="sm" className="mt-3">
                <Link href={devResetUrl}>Open reset link <ArrowRight className="h-3.5 w-3.5" /></Link>
              </Button>
            </AuthNotice>
          ) : (
            <p className="text-sm text-muted-foreground">An email adapter delivers the link in production deployments.</p>
          )}
          <Button asChild variant="ghost" className="w-full">
            <Link href="/login"><ArrowLeft className="h-4 w-4" /> Back to sign in</Link>
          </Button>
        </div>
      ) : (
        <form onSubmit={handleSubmit(onSubmit)} className="space-y-4" noValidate>
          {formError ? <AuthError message={formError} /> : null}
          <div className="space-y-1.5">
            <Label htmlFor="forgot-email">Email address</Label>
            <Input id="forgot-email" type="email" autoComplete="email" placeholder="you@company.com" autoFocus aria-invalid={!!errors.email} {...register("email")} />
            {errors.email ? <p className="text-xs text-destructive">{errors.email.message}</p> : null}
          </div>
          <Button type="submit" className="w-full" size="lg" loading={isSubmitting}>
            Send reset link
          </Button>
          <Button asChild variant="ghost" className="w-full">
            <Link href="/login"><ArrowLeft className="h-4 w-4" /> Back to sign in</Link>
          </Button>
        </form>
      )}
    </AuthShell>
  );
}
