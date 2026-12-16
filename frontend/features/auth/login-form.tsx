"use client";

import * as React from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQueryClient } from "@tanstack/react-query";
import { Eye, EyeOff } from "lucide-react";
import { toast } from "sonner";
import { AuthError, AuthShell } from "@/features/auth/auth-shell";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import type { Me } from "@/types/api";

const schema = z.object({
  email: z.string().trim().email("Enter a valid email address"),
  password: z.string().min(1, "Enter your password"),
  code: z.string().trim().optional(),
});
type FormValues = z.infer<typeof schema>;

export function LoginForm() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const queryClient = useQueryClient();
  const { me } = useAuth();
  const [formError, setFormError] = React.useState<string | null>(null);
  const [mfaRequired, setMfaRequired] = React.useState(false);
  const [showPassword, setShowPassword] = React.useState(false);
  const nextParam = searchParams.get("next");
  const nextPath = nextParam && nextParam.startsWith("/app") ? nextParam : "/app";

  React.useEffect(() => {
    if (me && !mfaRequired) {
      router.replace(nextPath);
    }
  }, [me, mfaRequired, nextPath, router]);

  const {
    register,
    handleSubmit,
    setError,
    clearErrors,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { email: "", password: "", code: "" } });

  async function onSubmit(values: FormValues) {
    setFormError(null);
    try {
      const me = await apiFetch<Me>("/auth/login", {
        method: "POST",
        body: { email: values.email, password: values.password, code: mfaRequired ? values.code?.trim() || undefined : undefined },
      });
      queryClient.setQueryData(["me"], me);
      toast.success(`Welcome back, ${me.user.name.split(" ")[0]}`);
      router.replace(nextPath);
    } catch (error) {
      if (error instanceof ApiError && error.code === "MFA_REQUIRED") {
        setMfaRequired(true);
        setFormError(null);
        clearErrors("code");
        toast.info("Enter the 6-digit code from your authenticator app");
        return;
      }
      if (error instanceof ApiError && error.code === "INVALID_MFA_CODE") {
        setFormError("That verification code is invalid or has expired. Try again or use a recovery code.");
        return;
      }
      if (error instanceof ApiError && error.code === "INVALID_CREDENTIALS") {
        setFormError("Invalid email or password.");
        return;
      }
      setFormError(errorMessage(error));
    }
  }

  return (
    <AuthShell>
      <div className="mb-6">
        <h1 className="text-[22px] font-semibold leading-tight tracking-tight">Sign in</h1>
        <p className="mt-1.5 text-[13px] text-muted-foreground">Access your organization&apos;s environments and secrets.</p>
      </div>

      <form onSubmit={handleSubmit(onSubmit)} className="space-y-4" noValidate>
        {formError ? <AuthError message={formError} /> : null}
        {mfaRequired ? (
          <div className="rounded-md border border-primary/25 bg-primary/[0.06] px-3 py-2.5 text-sm">
            Multi-factor authentication is enabled for this account.
          </div>
        ) : null}

        <div className="space-y-1.5">
          <Label htmlFor="email">Email address</Label>
          <Input id="email" type="email" autoComplete="email" placeholder="you@company.com" aria-invalid={!!errors.email} {...register("email")} onChange={(e) => { setMfaRequired(false); register("email").onChange(e); }} />
          {errors.email ? <p className="text-xs text-destructive">{errors.email.message}</p> : null}
        </div>

        <div className="space-y-1.5">
          <div className="flex items-center justify-between">
            <Label htmlFor="password">Password</Label>
            {!mfaRequired ? (
              <Link href="/forgot-password" className="text-xs font-medium text-muted-foreground underline-offset-4 hover:text-foreground hover:underline">
                Forgot password?
              </Link>
            ) : null}
          </div>
          <div className="relative">
            <Input
              id="password"
              type={showPassword ? "text" : "password"}
              autoComplete="current-password"
              placeholder="Enter your password"
              className="pr-10"
              aria-invalid={!!errors.password}
              {...register("password")}
            />
            <button
              type="button"
              onClick={() => setShowPassword((v) => !v)}
              className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded p-0.5 text-muted-foreground hover:text-foreground"
              aria-label={showPassword ? "Hide password" : "Show password"}
            >
              {showPassword ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
            </button>
          </div>
          {errors.password ? <p className="text-xs text-destructive">{errors.password.message}</p> : null}
        </div>

        {mfaRequired ? (
          <div className="space-y-1.5">
            <Label htmlFor="code">Authentication code</Label>
            <Input
              id="code"
              inputMode="text"
              autoComplete="one-time-code"
              placeholder="6-digit code or recovery code"
              autoFocus
              aria-invalid={!!errors.code}
              {...register("code", { required: "Enter your authentication code" })}
              onFocus={(e) => {
                const target = e.currentTarget;
                window.setTimeout(() => target.scrollIntoView({ block: "nearest" }), 50);
              }}
            />
            {errors.code ? <p className="text-xs text-destructive">{errors.code.message}</p> : null}
            <p className="text-xs text-muted-foreground">You can also enter one of your one-time recovery codes.</p>
          </div>
        ) : null}

        <Button type="submit" className="w-full" size="lg" loading={isSubmitting}>
          {mfaRequired ? "Verify & sign in" : "Sign in"}
        </Button>
      </form>

      <p className="mt-5 text-center text-[13px] text-muted-foreground">
        New to Nexora?{" "}
        <Link href="/register" className="font-medium text-foreground underline-offset-4 hover:underline">
          Create an account
        </Link>
      </p>
    </AuthShell>
  );
}
