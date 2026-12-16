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
import { AuthError, AuthNotice, AuthShell } from "@/features/auth/auth-shell";
import { AuthDivider, OAuthButtons } from "@/features/auth/oauth-buttons";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Skeleton } from "@/components/ui/feedback";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { hasOAuthProvider, useAuthProviders } from "@/lib/auth-config";
import type { Me } from "@/types/api";

function passwordIssues(password: string): string[] {
  const issues: string[] = [];
  if (password.length < 12) issues.push("at least 12 characters");
  if (password.length > 128) issues.push("at most 128 characters");
  const classes = [/[A-Z]/, /[a-z]/, /\d/, /[^A-Za-z0-9]/].filter((regex) => regex.test(password)).length;
  if (classes < 3) issues.push("uppercase, lowercase, digit, and symbol (at least three)");
  return issues;
}

const schema = z
  .object({
    name: z.string().trim().min(1, "Enter your name").max(120, "Name is too long"),
    email: z.string().trim().email("Enter a valid email address"),
    organizationName: z.string().trim().max(80, "Organization name is too long").optional(),
    password: z.string().min(1, "Choose a password"),
    confirmPassword: z.string().min(1, "Confirm your password"),
  })
  .superRefine((values, ctx) => {
    const issues = passwordIssues(values.password);
    if (issues.length > 0) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["password"], message: `Use ${issues.join(" and ")}` });
    }
    if (values.password !== values.confirmPassword) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["confirmPassword"], message: "Passwords do not match" });
    }
  });
type FormValues = z.infer<typeof schema>;

export function RegisterForm() {
  const router = useRouter();
  const searchParams = useSearchParams();
  const queryClient = useQueryClient();
  const inviteToken = searchParams.get("invite");
  const isInvite = Boolean(inviteToken);
  const providersQuery = useAuthProviders();
  const providers = providersQuery.data;
  const localEnabled = providers?.localEnabled ?? false;
  const oauthNextPath = isInvite ? `/invite/${inviteToken}` : "/app";
  const [formError, setFormError] = React.useState<string | null>(null);
  const [showPassword, setShowPassword] = React.useState(false);

  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({
    resolver: zodResolver(schema),
    defaultValues: { name: "", email: "", organizationName: "", password: "", confirmPassword: "" },
  });

  async function onSubmit(values: FormValues) {
    setFormError(null);
    try {
      const me = await apiFetch<Me>("/auth/register", {
        method: "POST",
        body: {
          name: values.name,
          email: values.email,
          password: values.password,
          organizationName: isInvite ? undefined : values.organizationName,
          inviteToken: inviteToken ?? undefined,
        },
      });
      queryClient.setQueryData(["me"], me);
      toast.success(isInvite ? "Invitation accepted. Welcome to the team." : "Workspace created. Welcome to Nexora.");
      router.replace("/app");
    } catch (error) {
      if (error instanceof ApiError) {
        if (error.code === "EMAIL_IN_USE") {
          setFormError("An account already exists for this email. Try signing in instead.");
          return;
        }
        if (error.code === "INVITE_EMAIL_MISMATCH") {
          setFormError("Use the email address that was invited, or ask an admin for a new invitation.");
          return;
        }
        if (error.code === "INVITATION_EXPIRED" || error.code === "INVITATION_ACCEPTED" || error.code === "INVALID_INVITATION") {
          setFormError("This invitation is no longer valid. Ask an organization admin to send a new one.");
          return;
        }
      }
      setFormError(errorMessage(error));
    }
  }

  if (providersQuery.isLoading) {
    return (
      <AuthShell>
        <div className="mb-6">
          <h1 className="text-[22px] font-semibold leading-tight tracking-tight">{isInvite ? "Accept your invitation" : "Create your account"}</h1>
          <p className="mt-1.5 text-[13px] text-muted-foreground">Checking sign-in options…</p>
        </div>
        <div className="space-y-2">
          <Skeleton className="h-10 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      </AuthShell>
    );
  }

  if (!localEnabled) {
    return (
      <AuthShell>
        <div className="mb-6">
          <h1 className="text-[22px] font-semibold leading-tight tracking-tight">{isInvite ? "Accept your invitation" : "Create your account"}</h1>
          <p className="mt-1.5 text-[13px] text-muted-foreground">
            {isInvite
              ? "Continue with Google or GitHub using the invited email address to join your team."
              : "Continue with Google or GitHub — your Nexora account is created automatically."}
          </p>
        </div>
        {providers && hasOAuthProvider(providers) ? (
          <OAuthButtons providers={providers} nextPath={oauthNextPath} />
        ) : (
          <AuthError message="No sign-in method is configured. Add Google or GitHub OAuth credentials, or enable local sign-in." />
        )}
        <p className="mt-5 text-center text-[13px] text-muted-foreground">
          Already have an account?{" "}
          <Link href={isInvite ? `/login?next=${encodeURIComponent(oauthNextPath)}` : "/login"} className="font-medium text-foreground underline-offset-4 hover:underline">
            Sign in
          </Link>
        </p>
      </AuthShell>
    );
  }

  return (
    <AuthShell>
      <div className="mb-6">
        <h1 className="text-[22px] font-semibold leading-tight tracking-tight">{isInvite ? "Accept your invitation" : "Create your account"}</h1>
        <p className="mt-1.5 text-[13px] text-muted-foreground">
          {isInvite
            ? "Finish creating your account to join the organization you were invited to."
            : "Set up your organization and start syncing environments."}
        </p>
      </div>

      {providers && hasOAuthProvider(providers) ? (
        <>
          <OAuthButtons providers={providers} nextPath={oauthNextPath} />
          <AuthDivider label="or sign up with email" />
        </>
      ) : null}

      <form noValidate onSubmit={handleSubmit(onSubmit)} className="space-y-4">
        {formError ? <AuthError message={formError} /> : null}
        {isInvite ? (
          <AuthNotice>
            You&apos;re signing up through an invitation. Use the email address the invitation was sent to.
          </AuthNotice>
        ) : null}
        <div className="space-y-1.5">
          <Label htmlFor="name">Full name</Label>
          <Input id="name" autoComplete="name" placeholder="Your full name" aria-invalid={!!errors.name} {...register("name")} />
          {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="email">Work email</Label>
          <Input id="email" type="email" autoComplete="email" placeholder="you@company.com" aria-invalid={!!errors.email} {...register("email")} />
          {errors.email ? <p className="text-xs text-destructive">{errors.email.message}</p> : null}
        </div>
        {!isInvite ? (
          <div className="space-y-1.5">
            <Label htmlFor="organizationName">Organization name</Label>
            <Input id="organizationName" autoComplete="organization" placeholder="Organization name" aria-invalid={!!errors.organizationName} {...register("organizationName")} />
            {errors.organizationName ? <p className="text-xs text-destructive">{errors.organizationName.message}</p> : null}
          </div>
        ) : null}
        <div className="space-y-1.5">
          <Label htmlFor="password">Password</Label>
          <div className="relative">
            <Input
              id="password"
              type={showPassword ? "text" : "password"}
              autoComplete="new-password"
              placeholder="At least 12 characters"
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
          {errors.password ? <p className="text-xs text-destructive">{errors.password.message}</p> : <p className="text-xs text-muted-foreground">12+ characters with at least three of: uppercase, lowercase, digit, symbol.</p>}
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="confirmPassword">Confirm password</Label>
          <Input id="confirmPassword" type={showPassword ? "text" : "password"} autoComplete="new-password" placeholder="Repeat your password" aria-invalid={!!errors.confirmPassword} {...register("confirmPassword")} />
          {errors.confirmPassword ? <p className="text-xs text-destructive">{errors.confirmPassword.message}</p> : null}
        </div>
        <Button type="submit" className="w-full" size="lg" loading={isSubmitting}>
          {isInvite ? "Create account & join" : "Create account"}
        </Button>
      </form>

      <p className="mt-5 text-center text-[13px] text-muted-foreground">
        Already have an account?{" "}
        <Link href="/login" className="font-medium text-foreground underline-offset-4 hover:underline">
          Sign in
        </Link>
      </p>
    </AuthShell>
  );
}
