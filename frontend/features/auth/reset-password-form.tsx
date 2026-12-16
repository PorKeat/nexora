"use client";

import * as React from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { ArrowRight, CheckCircle2 } from "lucide-react";
import { toast } from "sonner";
import { AuthError, AuthShell } from "@/features/auth/auth-shell";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";

const schema = z
  .object({
    password: z.string().min(1, "Choose a new password"),
    confirmPassword: z.string().min(1, "Confirm your new password"),
  })
  .superRefine((values, ctx) => {
    const classes = [/[A-Z]/, /[a-z]/, /\d/, /[^A-Za-z0-9]/].filter((regex) => regex.test(values.password)).length;
    if (values.password.length < 12 || values.password.length > 128) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["password"], message: "Use between 12 and 128 characters" });
    } else if (classes < 3) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["password"], message: "Include at least three of: uppercase, lowercase, digit, symbol" });
    }
    if (values.password !== values.confirmPassword) {
      ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["confirmPassword"], message: "Passwords do not match" });
    }
  });
type FormValues = z.infer<typeof schema>;

export function ResetPasswordForm() {
  const searchParams = useSearchParams();
  const router = useRouter();
  const token = searchParams.get("token") ?? "";
  const [done, setDone] = React.useState(false);
  const [formError, setFormError] = React.useState<string | null>(null);
  const {
    register,
    handleSubmit,
    formState: { errors, isSubmitting },
  } = useForm<FormValues>({ resolver: zodResolver(schema), defaultValues: { password: "", confirmPassword: "" } });

  async function onSubmit(values: FormValues) {
    setFormError(null);
    try {
      await apiFetch<void>("/auth/reset-password", { method: "POST", body: { token, newPassword: values.password } });
      setDone(true);
      toast.success("Password updated. Sign in with your new password.");
    } catch (error) {
      if (error instanceof ApiError && error.code === "INVALID_RESET_TOKEN") {
        setFormError("This reset link is invalid, expired, or has already been used.");
      } else {
        setFormError(errorMessage(error));
      }
    }
  }

  return (
    <AuthShell>
      <div className="mb-6">
        <h1 className="text-[22px] font-semibold leading-tight tracking-tight">Choose a new password</h1>
        <p className="mt-1.5 text-[13px] text-muted-foreground">Resetting your password signs out all existing sessions.</p>
      </div>
      {!token ? (
        <div className="space-y-4">
          <AuthError message="This reset link is missing its token. Request a new link to continue." />
          <Button asChild variant="outline" className="w-full"><Link href="/forgot-password">Request a new link</Link></Button>
        </div>
      ) : done ? (
        <div className="space-y-4">
          <div className="flex items-start gap-3 rounded-lg border border-success/25 bg-success/10 p-4 text-sm">
            <CheckCircle2 className="mt-0.5 h-5 w-5 shrink-0 text-success" />
            <div>
              <p className="font-medium">Password updated</p>
              <p className="mt-1 text-muted-foreground">Your password was changed and all previous sessions were revoked.</p>
            </div>
          </div>
          <Button className="w-full" size="lg" onClick={() => router.replace("/login")}>
            Continue to sign in <ArrowRight className="h-4 w-4" />
          </Button>
        </div>
      ) : (
        <form onSubmit={handleSubmit(onSubmit)} className="space-y-4" noValidate>
          {formError ? <AuthError message={formError} /> : null}
          <div className="space-y-1.5">
            <Label htmlFor="new-password">New password</Label>
            <Input id="new-password" type="password" autoComplete="new-password" placeholder="At least 12 characters" autoFocus aria-invalid={!!errors.password} {...register("password")} />
            {errors.password ? <p className="text-xs text-destructive">{errors.password.message}</p> : <p className="text-xs text-muted-foreground">12+ characters with at least three of: uppercase, lowercase, digit, symbol.</p>}
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="confirm-new-password">Confirm new password</Label>
            <Input id="confirm-new-password" type="password" autoComplete="new-password" placeholder="Repeat your new password" aria-invalid={!!errors.confirmPassword} {...register("confirmPassword")} />
            {errors.confirmPassword ? <p className="text-xs text-destructive">{errors.confirmPassword.message}</p> : null}
          </div>
          <Button type="submit" className="w-full" size="lg" loading={isSubmitting}>
            Update password
          </Button>
        </form>
      )}
    </AuthShell>
  );
}
