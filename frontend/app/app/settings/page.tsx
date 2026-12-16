"use client";

import * as React from "react";
import { useRouter } from "next/navigation";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { QRCodeSVG } from "qrcode.react";
import { CheckCircle2, Copy, KeyRound, Laptop, Lock, LogOut, MonitorSmartphone, Save, ShieldCheck, ShieldOff, Smartphone, UserRound } from "lucide-react";
import { toast } from "sonner";
import { PageHeader } from "@/components/layout/page-header";
import { Avatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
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
import { apiFetch, errorMessage } from "@/lib/api";
import { useAuthProviders } from "@/lib/auth-config";
import { useAuth } from "@/lib/auth";
import { copyToClipboard, formatDate, formatRelative } from "@/lib/utils";
import type { SessionView, User } from "@/types/api";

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
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2"><UserRound className="h-4 w-4 text-primary" /> Profile</CardTitle>
        <CardDescription>Your name is shown next to changes and secret reveals across the workspace.</CardDescription>
      </CardHeader>
      <CardContent>
        <div className="mb-5 flex items-center gap-3">
          <Avatar name={user.name} size="lg" />
          <div>
            <div className="text-sm font-medium">{user.name}</div>
            <div className="text-xs text-muted-foreground">{user.email} · joined {formatDate(user.createdAt, false)}</div>
          </div>
        </div>
        <form onSubmit={handleSubmit(save)} className="grid gap-4 sm:grid-cols-2">
          <div className="space-y-1.5">
            <Label htmlFor="profile-name">Full name</Label>
            <Input id="profile-name" autoComplete="name" aria-invalid={!!errors.name} {...register("name")} />
            {errors.name ? <p className="text-xs text-destructive">{errors.name.message}</p> : null}
          </div>
          <div className="space-y-1.5">
            <Label htmlFor="profile-email">Email address</Label>
            <Input id="profile-email" value={user.email} disabled readOnly />
            <p className="text-[11px] text-muted-foreground">Email changes are not self-service; contact an organization owner.</p>
          </div>
          <div className="sm:col-span-2 flex justify-end">
            <Button type="submit" size="sm" loading={isSubmitting} disabled={!isDirty || isSubmitting}><Save /> Save profile</Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

function PasswordCard() {
  const {
    register,
    handleSubmit,
    reset,
    formState: { errors, isSubmitting },
  } = useForm<PasswordValues>({ resolver: zodResolver(passwordSchema), defaultValues: { currentPassword: "", newPassword: "", confirmPassword: "" } });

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
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2"><KeyRound className="h-4 w-4 text-primary" /> Password</CardTitle>
        <CardDescription>Changing your password revokes every other active session and all pending reset links.</CardDescription>
      </CardHeader>
      <CardContent>
        <form onSubmit={handleSubmit(change)} className="grid gap-4 sm:grid-cols-3" noValidate>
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
          <div className="sm:col-span-3 flex justify-end">
            <Button type="submit" size="sm" loading={isSubmitting}><Lock /> Update password</Button>
          </div>
        </form>
      </CardContent>
    </Card>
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
    <Card>
      <CardHeader className="flex-row items-start justify-between space-y-0">
        <div>
          <CardTitle className="flex items-center gap-2"><ShieldCheck className="h-4 w-4 text-primary" /> Multi-factor authentication</CardTitle>
          <CardDescription className="mt-1.5">Add a TOTP authenticator app (1Password, Google Authenticator, etc.) as a second factor for browser and CLI sign-in.</CardDescription>
        </div>
        {user.mfaEnabled ? <Badge variant="success">Enabled</Badge> : <Badge variant="outline">Off</Badge>}
      </CardHeader>
      <CardContent className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-xl text-xs leading-relaxed text-muted-foreground">
          {user.mfaEnabled
            ? "Signing in now requires a 6-digit code or a one-time recovery code. You'll receive ten recovery codes when you disable and re-enable MFA."
            : "Recovery codes are generated once when you enable MFA. Store them somewhere safe — each code works a single time if you lose your authenticator."}
        </p>
        {user.mfaEnabled ? (
          <Button variant="outline" size="sm" onClick={() => { setDisablePassword(""); setDisableCode(""); setDisableOpen(true); }}><ShieldOff /> Disable MFA</Button>
        ) : (
          <Button size="sm" loading={busy} onClick={() => void beginSetup()}><ShieldCheck /> Set up MFA</Button>
        )}
      </CardContent>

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
    </Card>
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
    <Card>
      <CardHeader className="flex-row items-start justify-between space-y-0">
        <div>
          <CardTitle className="flex items-center gap-2"><MonitorSmartphone className="h-4 w-4 text-primary" /> Active sessions</CardTitle>
          <CardDescription className="mt-1.5">Browser sessions are opaque tokens stored hashed. Revoking a session takes effect on its next request.</CardDescription>
        </div>
        <Button variant="outline" size="sm" onClick={() => setRevokeOthersOpen(true)} disabled={sessions.length <= 1}><LogOut /> Revoke others</Button>
      </CardHeader>
      <CardContent>
        {query.isLoading ? (
          <div className="space-y-3">{Array.from({ length: 2 }).map((_, i) => <Skeleton key={i} className="h-14 w-full" />)}</div>
        ) : query.isError ? (
          <ErrorState message={errorMessage(query.error)} onRetry={() => void query.refetch()} />
        ) : (
          <div className="divide-y rounded-lg border">
            {sessions.map((session) => {
              const agent = describeAgent(session.userAgent);
              return (
                <div key={session.id} className="flex flex-wrap items-center gap-3 px-3.5 py-3">
                  <span className="flex h-8 w-8 items-center justify-center rounded-md border bg-background text-muted-foreground"><agent.icon className="h-3.5 w-3.5" /></span>
                  <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="text-[13px] font-medium">{agent.label}</span>
                      {session.current ? <Badge variant="success">This device</Badge> : null}
                    </div>
                    <div className="mt-0.5 flex flex-wrap items-center gap-x-2 gap-y-0.5 text-[11px] text-muted-foreground">
                      <span className="font-mono">{session.ipAddress ?? "unknown IP"}</span>
                      <span>·</span>
                      <span>Last active {formatRelative(session.lastUsedAt)}</span>
                      <span>·</span>
                      <span>Expires {formatDate(session.expiresAt, false)}</span>
                    </div>
                  </div>
                  <Button variant="ghost" size="sm" className="h-8 text-xs text-muted-foreground hover:text-destructive" onClick={() => { if (session.current) setRevokingId(session.id); else void revoke(session); }} disabled={busy}>
                    {session.current ? "Sign out" : "Revoke"}
                  </Button>
                </div>
              );
            })}
          </div>
        )}
      </CardContent>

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
    </Card>
  );
}

export default function SettingsPage() {
  const { user } = useAuth();
  const providersQuery = useAuthProviders();
  const localEnabled = providersQuery.data?.localEnabled ?? false;
  if (!user) return null;
  return (
    <div className="mx-auto max-w-4xl">
      <PageHeader title="Personal settings" description="Manage your profile, sign-in security, multi-factor authentication, and active sessions." />
      <div className="space-y-5">
        <ProfileCard user={user} />
        {localEnabled ? <PasswordCard /> : null}
        {localEnabled ? <MfaCard user={user} /> : null}
        <SessionsCard />
      </div>
    </div>
  );
}
