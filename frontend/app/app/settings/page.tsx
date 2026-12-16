"use client";

import * as React from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { QRCodeSVG } from "qrcode.react";
import { ArrowUpRight, Building2, Check, CheckCircle2, Copy, KeyRound, Laptop, Lock, LogOut, MonitorSmartphone, Save, ShieldCheck, ShieldOff, Smartphone, UserRound } from "lucide-react";
import { toast } from "sonner";
import { Avatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { ErrorState, Skeleton } from "@/components/ui/feedback";
import { OrgRoleBadge } from "@/components/domain";
import { SettingsCard, SettingsCardHeader, SettingsHero, SettingsIconTile } from "@/components/layout/settings-shell";
import { apiFetch, errorMessage } from "@/lib/api";
import { useAuthProviders } from "@/lib/auth-config";
import { useAuth } from "@/lib/auth";
import { cn, copyToClipboard, formatDate, formatRelative } from "@/lib/utils";
import type { OrgMembership, SessionView, User } from "@/types/api";

function passwordProblem(password: string): string | null {
  if (password.length < 12 || password.length > 128) return "Use between 12 and 128 characters";
  const classes = [/[A-Z]/, /[a-z]/, /\d/, /[^A-Za-z0-9]/].filter((r) => r.test(password)).length;
  if (classes < 3) return "Include at least three of: uppercase, lowercase, digit, symbol";
  return null;
}

const profileSchema = z.object({ name: z.string().trim().min(1, "Name is required").max(120, "Use 120 characters or fewer") });
type ProfileValues = z.infer<typeof profileSchema>;

const passwordSchema = z
  .object({
    currentPassword: z.string().min(1, "Enter your current password"),
    newPassword: z.string().min(1, "Choose a new password"),
    confirmPassword: z.string().min(1, "Confirm your new password"),
  })
  .superRefine((values, ctx) => {
    const problem = passwordProblem(values.newPassword);
    if (problem) ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["newPassword"], message: problem });
    if (values.newPassword === values.currentPassword) ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["newPassword"], message: "New password must differ from the current password" });
    if (values.newPassword !== values.confirmPassword) ctx.addIssue({ code: z.ZodIssueCode.custom, path: ["confirmPassword"], message: "Passwords do not match" });
  });
type PasswordValues = z.infer<typeof passwordSchema>;

function describeAgent(agent?: string): { label: string; icon: React.ComponentType<{ className?: string }> } {
  if (!agent) return { label: "Unknown device", icon: Laptop };
  const lower = agent.toLowerCase();
  if (lower.includes("iphone") || lower.includes("android") || lower.includes("mobile")) return { label: "Mobile browser", icon: Smartphone };
  if (lower.includes("chrome")) return { label: "Chrome", icon: MonitorSmartphone };
  if (lower.includes("safari")) return { label: "Safari", icon: MonitorSmartphone };
  if (lower.includes("firefox")) return { label: "Firefox", icon: MonitorSmartphone };
  if (lower.includes("edge")) return { label: "Edge", icon: MonitorSmartphone };
  return { label: "Browser session", icon: Laptop };
}

function ProfileSummary({
  user,
  activeOrg,
  organizations,
  localEnabled,
}: {
  user: User;
  activeOrg: OrgMembership | null;
  organizations: OrgMembership[];
  localEnabled: boolean;
}) {
  return (
    <div className="relative overflow-hidden rounded-2xl border border-border/80 bg-card shadow-[0_1px_0_0_hsl(var(--foreground)/0.035)_inset,0_22px_54px_-46px_rgb(0_0_0/0.8)]">
      <div className="relative h-24 overflow-hidden bg-gradient-to-br from-primary/30 via-primary/10 to-transparent">
        <div aria-hidden className="absolute inset-0 opacity-50 [background-image:linear-gradient(to_right,hsl(var(--border)/0.6)_1px,transparent_1px),linear-gradient(to_bottom,hsl(var(--border)/0.6)_1px,transparent_1px)] [background-size:22px_22px] [mask-image:radial-gradient(ellipse_at_top_left,black,transparent_80%)]" />
        <div aria-hidden className="absolute -right-5 -top-10 h-32 w-32 rounded-full bg-primary/25 blur-2xl" />
        <div aria-hidden className="absolute inset-x-0 top-0 h-px bg-gradient-to-r from-transparent via-primary/50 to-transparent" />
      </div>
      <div className="relative px-4 pb-4">
        <div className="-mt-8 inline-flex rounded-full ring-4 ring-card">
          <Avatar name={user.name} size="lg" className="h-16 w-16 border-2 border-primary/20 bg-gradient-to-br from-primary/25 via-primary/10 to-card text-[17px] text-foreground shadow-[0_12px_28px_-12px_hsl(var(--primary)/0.65)]" />
        </div>
        <div className="mt-3 min-w-0">
          <h2 className="truncate text-[16px] font-semibold tracking-[-0.02em]">{user.name}</h2>
          <p className="mt-0.5 truncate text-xs text-muted-foreground">{user.email}</p>
        </div>
        <div className="mt-3 flex flex-wrap gap-1.5">
          {activeOrg ? (
            <Badge variant="outline" className="max-w-full gap-1">
              <Building2 className="h-3 w-3 shrink-0" /> <span className="truncate">{activeOrg.name}</span>
            </Badge>
          ) : null}
          {activeOrg ? <OrgRoleBadge role={activeOrg.role} /> : null}
        </div>
        <dl className="mt-4 grid grid-cols-2 gap-2 border-t border-border/60 pt-3 text-[11px]">
          <div className="rounded-lg border border-border/60 bg-background/40 px-2.5 py-2">
            <dt className="text-muted-foreground">Joined</dt>
            <dd className="mt-1 text-[12px] font-medium">{formatDate(user.createdAt, false)}</dd>
          </div>
          <div className="rounded-lg border border-border/60 bg-background/40 px-2.5 py-2">
            <dt className="text-muted-foreground">Organizations</dt>
            <dd className="mt-1 text-[12px] font-medium tabular-nums">{organizations.length}</dd>
          </div>
        </dl>
        <div className="mt-3 flex flex-wrap gap-1.5">
          <Badge variant={user.mfaEnabled ? "success" : "outline"}>{user.mfaEnabled ? "MFA enabled" : "MFA off"}</Badge>
          <Badge variant="neutral">{localEnabled ? "Local account" : "Social account"}</Badge>
        </div>
        <Link
          href="/app/tokens"
          className="group mt-4 flex items-center justify-between rounded-xl border border-border/70 bg-background/40 px-3 py-2.5 text-[12px] font-medium transition-colors hover:border-primary/30 hover:bg-accent/40 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          <span className="flex items-center gap-2"><KeyRound className="h-3.5 w-3.5 text-primary" /> API tokens</span>
          <ArrowUpRight className="h-3.5 w-3.5 text-muted-foreground transition-all group-hover:-translate-y-0.5 group-hover:translate-x-0.5 group-hover:text-primary" />
        </Link>
      </div>
    </div>
  );
}

function ProfileCard({ user }: { user: User }) {
  const queryClient = useQueryClient();
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting, isDirty },
  } = useForm<ProfileValues>({ resolver: zodResolver(profileSchema), defaultValues: { name: user.name } });

  React.useEffect(() => {
    reset({ name: user.name });
  }, [user.name, reset]);

  async function save(values: ProfileValues) {
    try {
      const updated = await apiFetch<User>("/auth/profile", { method: "PATCH", body: values });
      await queryClient.invalidateQueries({ queryKey: ["me"] });
      reset({ name: updated.name });
      toast.success("Profile updated");
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  return (
    <SettingsCard>
      <SettingsCardHeader
        icon={UserRound}
        title="Profile"
        description="Your name is shown next to changes and secret reveals across the workspace."
        action={isDirty ? <Badge variant="warning">Unsaved changes</Badge> : undefined}
      />
      <div className="p-5">
        <form onSubmit={handleSubmit(save)} className="space-y-5">
          <div className="grid gap-4 sm:grid-cols-2">
            <div className="space-y-1.5">
              <Label htmlFor="profile-name">Full name</Label>
              <Input id="profile-name" autoComplete="name" aria-invalid={!!errors.name} {...register("name")} />
              {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="profile-email">Email address</Label>
              <Input id="profile-email" value={user.email} disabled readOnly className="bg-muted/30" />
              <p className="text-[11px] text-muted-foreground">Email changes are not self-service; contact an organization owner.</p>
            </div>
          </div>
          <div className="flex justify-end border-t border-border/60 pt-4">
            <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}><Save /> Save profile</Button>
          </div>
        </form>
      </div>
    </SettingsCard>
  );
}

function RequirementPill({ ok, label }: { ok: boolean; label: string }) {
  return (
    <span
      className={cn(
        "inline-flex items-center gap-1.5 rounded-full border px-2.5 py-1 text-[10.5px] font-medium transition-colors",
        ok ? "border-success/30 bg-success/10 text-success" : "border-border/70 bg-muted/30 text-muted-foreground",
      )}
    >
      <Check className={cn("h-3 w-3", ok ? "opacity-100" : "opacity-40")} /> {label}
    </span>
  );
}

function PasswordCard() {
  const {
    register,
    handleSubmit,
    reset,
    watch,
    formState: { errors, isSubmitting },
  } = useForm<PasswordValues>({ resolver: zodResolver(passwordSchema), defaultValues: { currentPassword: "", newPassword: "", confirmPassword: "" } });

  const newPassword = watch("newPassword") ?? "";
  const confirmPassword = watch("confirmPassword") ?? "";
  const lengthOk = newPassword.length >= 12 && newPassword.length <= 128;
  const classesOk = [/[A-Z]/, /[a-z]/, /\d/, /[^A-Za-z0-9]/].filter((r) => r.test(newPassword)).length >= 3;
  const matchOk = confirmPassword.length > 0 && newPassword === confirmPassword;

  async function change(values: PasswordValues) {
    try {
      await apiFetch<void>("/auth/password", { method: "POST", body: { currentPassword: values.currentPassword, newPassword: values.newPassword } });
      reset();
      toast.success("Password updated. Other sessions were signed out.");
    } catch (error) {
      toast.error(errorMessage(error));
    }
  }

  return (
    <SettingsCard>
      <SettingsCardHeader
        icon={KeyRound}
        tone="amber"
        title="Password"
        description="Changing your password revokes every other active session and all pending reset links."
      />
      <div className="p-5">
        <form onSubmit={handleSubmit(change)} className="space-y-5" noValidate>
          <div className="grid gap-4 sm:grid-cols-3">
            <div className="space-y-1.5">
              <Label htmlFor="current-password">Current password</Label>
              <Input id="current-password" type="password" autoComplete="current-password" aria-invalid={!!errors.currentPassword} {...register("currentPassword")} />
              {errors.currentPassword ? <p className="text-xs text-destructive">{errors.currentPassword.message}</p> : null}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="new-password">New password</Label>
              <Input id="new-password" type="password" autoComplete="new-password" aria-invalid={!!errors.newPassword} {...register("newPassword")} />
              {errors.newPassword ? <p className="text-xs text-destructive">{errors.newPassword.message}</p> : <p className="text-[11px] text-muted-foreground">12+ characters, three character classes.</p>}
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="confirm-new-password">Confirm new password</Label>
              <Input id="confirm-new-password" type="password" autoComplete="new-password" aria-invalid={!!errors.confirmPassword} {...register("confirmPassword")} />
              {errors.confirmPassword ? <p className="text-xs text-destructive">{errors.confirmPassword.message}</p> : null}
            </div>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <span className="text-[11px] text-muted-foreground">Password strength</span>
            <RequirementPill ok={lengthOk} label="12+ characters" />
            <RequirementPill ok={classesOk} label="3 character classes" />
            <RequirementPill ok={matchOk} label="Passwords match" />
          </div>
          <div className="flex justify-end border-t border-border/60 pt-4">
            <Button type="submit" size="sm" loading={isSubmitting}><Lock /> Update password</Button>
          </div>
        </form>
      </div>
    </SettingsCard>
  );
}

function MfaCard({ user }: { user: User }) {
  const queryClient = useQueryClient();
  const [setupData, setSetupData] = React.useState<{ secret: string; otpauthUri: string } | null>(null);
  const [setupOpen, setSetupOpen] = React.useState(false);
  const [confirmCode, setConfirmCode] = React.useState("");
  const [recoveryCodes, setRecoveryCodes] = React.useState<string[] | null>(null);
  const [busy, setBusy] = React.useState(false);
  const [disableOpen, setDisableOpen] = React.useState(false);
  const [disablePassword, setDisablePassword] = React.useState("");
  const [disableCode, setDisableCode] = React.useState("");
  const [disabling, setDisabling] = React.useState(false);

  async function beginSetup() {
    setBusy(true);
    try {
      const data = await apiFetch<{ secret: string; otpauthUri: string }>("/auth/mfa/setup", { method: "POST" });
      setSetupData(data);
      setConfirmCode("");
      setRecoveryCodes(null);
      setSetupOpen(true);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function confirmSetup(e: React.FormEvent) {
    e.preventDefault();
    if (!/^\d{6}$/.test(confirmCode.trim())) {
      toast.error("Enter the 6-digit code from your authenticator app");
      return;
    }
    setBusy(true);
    try {
      const result = await apiFetch<{ recoveryCodes: string[] }>("/auth/mfa/confirm", { method: "POST", body: { code: confirmCode.trim() } });
      setRecoveryCodes(result.recoveryCodes);
      await queryClient.invalidateQueries({ queryKey: ["me"] });
      toast.success("Multi-factor authentication enabled");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function disableMfa(e: React.FormEvent) {
    e.preventDefault();
    setDisabling(true);
    try {
      await apiFetch<void>("/auth/mfa/disable", { method: "POST", body: { password: disablePassword, code: disableCode.trim() } });
      await queryClient.invalidateQueries({ queryKey: ["me"] });
      setDisableOpen(false);
      setDisablePassword("");
      setDisableCode("");
      toast.success("Multi-factor authentication disabled");
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setDisabling(false);
    }
  }

  function closeSetup() {
    if (recoveryCodes) {
      setSetupOpen(false);
      setSetupData(null);
      setRecoveryCodes(null);
      setConfirmCode("");
    } else if (!busy) {
      setSetupOpen(false);
      setSetupData(null);
      setConfirmCode("");
    }
  }

  return (
    <>
      <SettingsCard>
        <SettingsCardHeader
          icon={ShieldCheck}
          tone={user.mfaEnabled ? "emerald" : "primary"}
          title="Multi-factor authentication"
          description="Add a TOTP authenticator app (1Password, Google Authenticator, etc.) as a second factor for browser and CLI sign-in."
          action={user.mfaEnabled ? <Badge variant="success">Enabled</Badge> : <Badge variant="outline">Off</Badge>}
        />
        <div className="p-5">
          {user.mfaEnabled ? (
            <div className="flex flex-col gap-4 rounded-xl border border-success/25 bg-gradient-to-br from-success/[0.08] via-background/40 to-background/30 p-4 sm:flex-row sm:items-center sm:justify-between">
              <div className="flex items-start gap-3">
                <SettingsIconTile icon={ShieldCheck} tone="emerald" />
                <div>
                  <p className="text-[13px] font-medium">Second factor is active</p>
                  <p className="mt-1 max-w-xl text-xs leading-relaxed text-muted-foreground">
                    Signing in requires a 6-digit code or a one-time recovery code. Recovery codes are generated again if you disable and re-enable MFA.
                  </p>
                </div>
              </div>
              <Button variant="outline" size="sm" className="shrink-0" onClick={() => { setDisablePassword(""); setDisableCode(""); setDisableOpen(true); }}>
                <ShieldOff /> Disable MFA
              </Button>
            </div>
          ) : (
            <div className="flex flex-col gap-4 rounded-xl border border-border/70 bg-gradient-to-br from-muted/40 via-background/30 to-background/20 p-4 sm:flex-row sm:items-center sm:justify-between">
              <div className="flex items-start gap-3">
                <SettingsIconTile icon={ShieldCheck} />
                <div>
                  <p className="text-[13px] font-medium">Add an authenticator app</p>
                  <p className="mt-1 max-w-xl text-xs leading-relaxed text-muted-foreground">
                    Use 1Password, Google Authenticator, or any TOTP app as a second factor for browser and CLI sign-in. You&apos;ll receive ten one-time recovery codes when you enable MFA and can store them somewhere safe.
                  </p>
                </div>
              </div>
              <Button size="sm" loading={busy} className="shrink-0" onClick={() => void beginSetup()}><ShieldCheck /> Set up MFA</Button>
            </div>
          )}
        </div>
      </SettingsCard>

      <Dialog open={setupOpen} onOpenChange={(open) => { if (!open) closeSetup(); }}>
        <DialogContent size="md">
          {recoveryCodes ? (
            <>
              <DialogHeader>
                <DialogTitle className="flex items-center gap-2"><CheckCircle2 className="h-4 w-4 text-success" /> Save your recovery codes</DialogTitle>
                <DialogDescription>
                  MFA is now enabled. These ten one-time codes are shown only once. Each code can be used instead of an authenticator code if you lose your device.
                </DialogDescription>
              </DialogHeader>
              <div className="rounded-lg border bg-muted/30 p-3">
                <div className="grid grid-cols-2 gap-2 font-mono text-[12.5px]">
                  {recoveryCodes.map((code) => <code key={code} className="rounded border bg-background px-2.5 py-1.5 text-center">{code}</code>)}
                </div>
              </div>
              <DialogFooter>
                <Button
                  variant="outline"
                  onClick={() => {
                    void copyToClipboard(recoveryCodes.join("\n")).then((ok) => {
                      if (ok) toast.success("Recovery codes copied");
                      else toast.error("Could not copy recovery codes");
                    });
                  }}
                >
                  <Copy /> Copy codes
                </Button>
                <Button onClick={closeSetup}>I&apos;ve saved these codes</Button>
              </DialogFooter>
            </>
          ) : setupData ? (
            <>
              <DialogHeader>
                <DialogTitle>Set up authenticator app</DialogTitle>
                <DialogDescription>Scan the QR code with your authenticator app, or enter the setup key manually, then confirm with a 6-digit code.</DialogDescription>
              </DialogHeader>
              <form onSubmit={confirmSetup} className="space-y-4">
                <div className="flex flex-col items-center gap-4 rounded-lg border bg-muted/20 p-4 sm:flex-row sm:items-start">
                  <div className="shrink-0 rounded-lg bg-white p-2.5 shadow-sm">
                    <QRCodeSVG value={setupData.otpauthUri} size={148} bgColor="#ffffff" fgColor="#0b0b0e" level="M" title="MFA setup QR code" />
                  </div>
                  <div className="min-w-0 flex-1 space-y-2 text-center sm:text-left">
                    <p className="text-xs font-medium">Can&apos;t scan? Enter this setup key manually:</p>
                    <div className="flex items-center justify-center gap-1.5 sm:justify-start">
                      <code className="select-all break-all rounded-md border bg-background px-2.5 py-1.5 text-left font-mono text-[11.5px]">{setupData.secret}</code>
                      <CopyButton value={setupData.secret} toastLabel="Setup key copied" />
                    </div>
                    <p className="text-[11px] leading-relaxed text-muted-foreground">Time-based, 30 second period, 6 digits. The pending secret expires after 10 minutes and is encrypted with the master key until confirmed.</p>
                  </div>
                </div>
                <div className="space-y-1.5">
                  <Label htmlFor="mfa-confirm-code">Verification code</Label>
                  <Input id="mfa-confirm-code" inputMode="numeric" autoComplete="one-time-code" placeholder="123456" maxLength={6} value={confirmCode} onChange={(e) => setConfirmCode(e.target.value.replace(/\D/g, ""))} className="w-[160px] font-mono tracking-[0.3em]" />
                </div>
                <DialogFooter>
                  <Button type="button" variant="outline" onClick={closeSetup} disabled={busy}>Cancel</Button>
                  <Button type="submit" loading={busy}><ShieldCheck /> Verify &amp; enable</Button>
                </DialogFooter>
              </form>
            </>
          ) : null}
        </DialogContent>
      </Dialog>

      <Dialog open={disableOpen} onOpenChange={(open) => { setDisableOpen(open); if (!open) { setDisablePassword(""); setDisableCode(""); } }}>
        <DialogContent size="sm">
          <DialogHeader>
            <DialogTitle>Disable multi-factor authentication</DialogTitle>
            <DialogDescription>Confirm with your password and a current authenticator code or unused recovery code. All recovery codes are deleted.</DialogDescription>
          </DialogHeader>
          <form onSubmit={disableMfa} className="space-y-4">
            <div className="space-y-1.5">
              <Label htmlFor="disable-password">Password</Label>
              <Input id="disable-password" type="password" autoComplete="current-password" value={disablePassword} onChange={(e) => setDisablePassword(e.target.value)} />
            </div>
            <div className="space-y-1.5">
              <Label htmlFor="disable-code">Authentication code</Label>
              <Input id="disable-code" autoComplete="one-time-code" placeholder="6-digit code or recovery code" value={disableCode} onChange={(e) => setDisableCode(e.target.value)} />
            </div>
            <DialogFooter>
              <Button type="button" variant="outline" onClick={() => setDisableOpen(false)}>Cancel</Button>
              <Button type="submit" variant="destructive" loading={disabling} disabled={!disablePassword || !disableCode.trim()}><ShieldOff /> Disable MFA</Button>
            </DialogFooter>
          </form>
        </DialogContent>
      </Dialog>
    </>
  );
}

function SessionsCard() {
  const queryClient = useQueryClient();
  const router = useRouter();
  const [revokingId, setRevokingId] = React.useState<string | null>(null);
  const [revokeOthersOpen, setRevokeOthersOpen] = React.useState(false);
  const [busy, setBusy] = React.useState(false);

  const query = useQuery<{ items: SessionView[] }>({
    queryKey: ["sessions"],
    queryFn: () => apiFetch<{ items: SessionView[] }>("/auth/sessions"),
  });

  async function revoke(session: SessionView) {
    setBusy(true);
    try {
      await apiFetch<void>(`/auth/sessions/${session.id}`, { method: "DELETE" });
      if (session.current) {
        queryClient.setQueryData(["me"], null);
        queryClient.clear();
        router.replace("/login");
        return;
      }
      await queryClient.invalidateQueries({ queryKey: ["sessions"] });
      toast.success("Session revoked");
      setRevokingId(null);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  async function revokeOthers() {
    setBusy(true);
    try {
      const result = await apiFetch<{ revoked: number }>("/auth/sessions/revoke-others", { method: "POST" });
      await queryClient.invalidateQueries({ queryKey: ["sessions"] });
      toast.success(result.revoked > 0 ? `${result.revoked} other session${result.revoked === 1 ? "" : "s"} revoked` : "No other active sessions");
      setRevokeOthersOpen(false);
    } catch (error) {
      toast.error(errorMessage(error));
    } finally {
      setBusy(false);
    }
  }

  const sessions = query.data?.items ?? [];

  return (
    <>
      <SettingsCard>
        <SettingsCardHeader
          icon={MonitorSmartphone}
          tone="sky"
          title="Active sessions"
          description="Browser sessions are opaque tokens stored hashed. Revoking a session takes effect on its next request."
          action={
            <>
              {query.data ? <Badge variant="outline">{sessions.length} active</Badge> : null}
              <Button variant="outline" size="sm" onClick={() => setRevokeOthersOpen(true)} disabled={sessions.length <= 1}><LogOut /> Revoke others</Button>
            </>
          }
        />
        <div className="p-5">
          {query.isLoading ? (
            <div className="space-y-3">{Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-16 rounded-xl" />)}</div>
          ) : query.isError ? (
            <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
          ) : (
            <div className="overflow-hidden rounded-xl border border-border/70">
              {sessions.map((session, index) => {
                const agent = describeAgent(session.userAgent);
                return (
                  <div
                    key={session.id}
                    className={cn(
                      "flex flex-wrap items-center gap-3 px-4 py-3.5 transition-colors hover:bg-accent/20",
                      index > 0 && "border-t border-border/60",
                      session.current && "bg-primary/[0.035]",
                    )}
                  >
                    <span
                      className={cn(
                        "flex h-9 w-9 shrink-0 items-center justify-center rounded-xl border",
                        session.current ? "border-primary/30 bg-primary/10 text-primary" : "border-border/70 bg-muted/30 text-muted-foreground",
                      )}
                    >
                      <agent.icon className="h-4 w-4" />
                    </span>
                    <div className="min-w-0 flex-1">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="text-[13px] font-medium">{agent.label}</span>
                        {session.current ? <Badge variant="success">This device</Badge> : null}
                      </div>
                      <div className="mt-1 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11px] text-muted-foreground">
                        <span className="font-mono">{session.ipAddress ?? "unknown IP"}</span>
                        <span className="text-muted-foreground/40">•</span>
                        <span>Last active {formatRelative(session.lastUsedAt)}</span>
                        <span className="text-muted-foreground/40">•</span>
                        <span>Expires {formatDate(session.expiresAt, false)}</span>
                      </div>
                    </div>
                    <Button
                      variant="ghost"
                      size="sm"
                      className="h-8 text-xs text-muted-foreground hover:text-destructive"
                      onClick={() => { if (session.current) setRevokingId(session.id); else void revoke(session); }}
                      disabled={busy}
                    >
                      {session.current ? "Sign out" : "Revoke"}
                    </Button>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </SettingsCard>

      <AlertDialog open={!!revokingId} onOpenChange={(open) => !open && setRevokingId(null)}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Sign out of this device?</AlertDialogTitle>
            <AlertDialogDescription>Your current browser session will be revoked and you&apos;ll be returned to the sign-in page.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction destructive disabled={busy} onClick={(e) => { e.preventDefault(); const current = sessions.find((s) => s.id === revokingId); if (current) void revoke(current); }}>Sign out</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>

      <AlertDialog open={revokeOthersOpen} onOpenChange={setRevokeOthersOpen}>
        <AlertDialogContent>
          <AlertDialogHeader>
            <AlertDialogTitle>Revoke all other sessions?</AlertDialogTitle>
            <AlertDialogDescription>Every browser session except this one is signed out immediately. CLI tokens are managed separately on the API Tokens page.</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter>
            <AlertDialogCancel>Cancel</AlertDialogCancel>
            <AlertDialogAction disabled={busy} onClick={(e) => { e.preventDefault(); void revokeOthers(); }}>Revoke other sessions</AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </>
  );
}

export default function SettingsPage() {
  const { user, activeOrg, organizations } = useAuth();
  const providersQuery = useAuthProviders();
  const localEnabled = providersQuery.data?.localEnabled ?? false;
  const providers = providersQuery.data;
  const socialCount = providers ? Number(providers.google) + Number(providers.github) : 0;
  const methodLabel = localEnabled && socialCount > 0 ? "Password + social" : localEnabled ? "Password sign-in" : socialCount > 0 ? "Social sign-in" : "Account security";

  if (!user) return null;

  const sections = [
    { href: "#profile", label: "Profile", icon: UserRound },
    ...(localEnabled ? [{ href: "#password", label: "Password", icon: KeyRound }] : []),
    ...(localEnabled ? [{ href: "#mfa", label: "Multi-factor authentication", icon: ShieldCheck }] : []),
    { href: "#sessions", label: "Active sessions", icon: MonitorSmartphone },
  ];

  return (
    <div>
      <SettingsHero
        active="personal"
        icon={UserRound}
        title="Personal settings"
        description="Manage your profile, sign-in security, multi-factor authentication, and active sessions."
        actions={<Badge variant="outline" className="gap-1.5"><ShieldCheck className="h-3 w-3" /> {methodLabel}</Badge>}
      />

      <div className="grid gap-5 lg:grid-cols-[280px_minmax(0,1fr)]">
        <aside className="space-y-4 lg:sticky lg:top-6 lg:self-start">
          <ProfileSummary user={user} activeOrg={activeOrg} organizations={organizations} localEnabled={localEnabled} />
          <nav aria-label="Personal settings sections" className="hidden rounded-2xl border border-border/80 bg-card p-2 lg:block">
            <p className="px-2.5 pb-1.5 pt-1.5 text-[11px] font-medium text-muted-foreground">On this page</p>
            {sections.map((section) => (
              <a
                key={section.href}
                href={section.href}
                className="group flex items-center gap-2.5 rounded-lg px-2.5 py-2 text-[12.5px] text-muted-foreground transition-colors hover:bg-accent/50 hover:text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              >
                <section.icon className="h-3.5 w-3.5 text-muted-foreground/80 group-hover:text-primary" />
                {section.label}
              </a>
            ))}
          </nav>
        </aside>

        <div className="min-w-0 space-y-5">
          <div id="profile" className="scroll-mt-6"><ProfileCard user={user} /></div>
          {localEnabled ? <div id="password" className="scroll-mt-6"><PasswordCard /></div> : null}
          {localEnabled ? <div id="mfa" className="scroll-mt-6"><MfaCard user={user} /></div> : null}
          <div id="sessions" className="scroll-mt-6"><SessionsCard /></div>
        </div>
      </div>
    </div>
  );
}
