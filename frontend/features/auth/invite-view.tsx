"use client";

import * as React from "react";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, Building2, Clock, Mail, ShieldCheck, UserPlus, XCircle } from "lucide-react";
import { toast } from "sonner";
import { AuthError, AuthNotice, AuthShell } from "@/features/auth/auth-shell";
import { AuthDivider, OAuthButtons } from "@/features/auth/oauth-buttons";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/feedback";
import { apiFetch, ApiError, errorMessage } from "@/lib/api";
import { hasOAuthProvider, useAuthProviders } from "@/lib/auth-config";
import { useAuth } from "@/lib/auth";
import { formatDate, titleCase } from "@/lib/utils";
import type { InvitationPublic, OrgMembership } from "@/types/api";

export function InviteView() {
  const params = useParams<{ token: string }>();
  const token = params.token;
  const router = useRouter();
  const { me, isLoading: authLoading, refresh, logout } = useAuth();
  const providersQuery = useAuthProviders();
  const providers = providersQuery.data;
  const localEnabled = providers?.localEnabled ?? false;
  const nextPath = `/invite/${token}`;
  const [accepting, setAccepting] = React.useState(false);
  const [acceptError, setAcceptError] = React.useState<string | null>(null);

  const inviteQuery = useQuery<InvitationPublic>({
    queryKey: ["invitation", token],
    queryFn: async () => {
      try {
        return await apiFetch<InvitationPublic>(`/invitations/${encodeURIComponent(token)}`, { suppressUnauthorizedEvent: true });
      } catch (error) {
        if (error instanceof ApiError && error.status === 410) {
          throw new Error("This invitation has already been accepted or has expired.");
        }
        if (error instanceof ApiError && error.status === 404) {
          throw new Error("This invitation link is invalid.");
        }
        throw error;
      }
    },
    retry: false,
  });

  async function accept() {
    setAccepting(true);
    setAcceptError(null);
    try {
      const membership = await apiFetch<OrgMembership>(`/invitations/${encodeURIComponent(token)}/accept`, { method: "POST" });
      await refresh();
      toast.success(`You joined ${membership.name}`);
      router.replace("/app");
    } catch (error) {
      if (error instanceof ApiError && (error.code === "INVITATION_ACCEPTED" || error.code === "INVITATION_EXPIRED")) {
        setAcceptError("This invitation is no longer valid. Ask an organization admin for a new one.");
      } else if (error instanceof ApiError && error.code === "INVITE_EMAIL_MISMATCH") {
        setAcceptError("This invitation was issued for a different email address. Sign in with the invited account.");
      } else {
        setAcceptError(errorMessage(error));
      }
    } finally {
      setAccepting(false);
    }
  }

  const invite = inviteQuery.data;
  const signedInEmail = me?.user.email;
  const emailMatches = Boolean(invite && signedInEmail && invite.email.toLowerCase() === signedInEmail.toLowerCase());

  return (
    <AuthShell>
      <div className="mb-6">
        <div className="mb-4 inline-flex h-9 w-9 items-center justify-center rounded-md border border-border bg-muted/50 text-primary">
          <UserPlus className="h-4 w-4" />
        </div>
        <h1 className="text-[22px] font-semibold leading-tight tracking-tight">You&apos;ve been invited</h1>
        <p className="mt-1.5 text-[13px] text-muted-foreground">Join your team&apos;s Nexora organization.</p>
      </div>

      {inviteQuery.isLoading || authLoading ? (
        <div className="space-y-3">
          <Skeleton className="h-24 w-full" />
          <Skeleton className="h-10 w-full" />
        </div>
      ) : inviteQuery.isError || !invite ? (
        <div className="space-y-4">
          <AuthError message={inviteQuery.isError ? errorMessage(inviteQuery.error) : "This invitation could not be loaded."} />
          <Button asChild variant="outline" className="w-full">
            <Link href="/login">Go to sign in</Link>
          </Button>
        </div>
      ) : (
        <div className="space-y-5">
          <div className="rounded-md border bg-background/50 p-4">
            <div className="flex items-center gap-2.5">
              <span className="flex h-8 w-8 items-center justify-center rounded-md bg-primary/15 text-primary">
                <Building2 className="h-4 w-4" />
              </span>
              <div>
                <p className="text-sm font-semibold">{invite.organizationName}</p>
                <p className="text-xs text-muted-foreground">Organization</p>
              </div>
              <Badge variant="orange" className="ml-auto">{titleCase(invite.role)}</Badge>
            </div>
            <dl className="mt-4 space-y-2.5 border-t pt-4 text-sm">
              <div className="flex items-center gap-2.5 text-muted-foreground">
                <Mail className="h-4 w-4 shrink-0" />
                <span>Invited email</span>
                <span className="ml-auto truncate font-medium text-foreground">{invite.email}</span>
              </div>
              <div className="flex items-center gap-2.5 text-muted-foreground">
                <Clock className="h-4 w-4 shrink-0" />
                <span>Expires</span>
                <span className="ml-auto font-medium text-foreground">{formatDate(invite.expiresAt)}</span>
              </div>
              <div className="flex items-start gap-2.5 text-muted-foreground">
                <ShieldCheck className="mt-0.5 h-4 w-4 shrink-0" />
                <span>{invite.role === "VIEWER" ? "Read-only access to projects you are added to." : invite.role === "DEVELOPER" ? "Manage configuration in projects you are added to." : "Administrative access to the organization."}</span>
              </div>
            </dl>
          </div>

          {acceptError ? <AuthError message={acceptError} /> : null}

          {!me ? (
            <div className="space-y-3">
              {providers && hasOAuthProvider(providers) ? (
                <>
                  <OAuthButtons providers={providers} nextPath={nextPath} />
                  {localEnabled ? <AuthDivider label="or continue with email" /> : null}
                </>
              ) : null}
              {(!providers || localEnabled) ? (
                <>
                  <Button asChild className="w-full" size="lg">
                    <Link href={`/register?invite=${encodeURIComponent(token)}`}>
                      Create an account to join <ArrowRight className="h-4 w-4" />
                    </Link>
                  </Button>
                  <Button asChild variant="outline" className="w-full">
                    <Link href={`/login?next=${encodeURIComponent(nextPath)}`}>I already have an account</Link>
                  </Button>
                </>
              ) : null}
              {providers && !localEnabled && !hasOAuthProvider(providers) ? (
                <AuthError message="No sign-in method is configured. Ask an organization admin to enable a provider." />
              ) : null}
              <p className="text-center text-xs text-muted-foreground">
                Use the email address this invitation was sent to ({invite.email}) when signing in.
              </p>
            </div>
          ) : emailMatches ? (
            <div className="space-y-3">
              <AuthNotice>
                Signed in as <span className="font-medium">{me.user.email}</span>. Accept to join {invite.organizationName}.
              </AuthNotice>
              <Button className="w-full" size="lg" loading={accepting} onClick={() => void accept()}>
                Accept invitation <ArrowRight className="h-4 w-4" />
              </Button>
            </div>
          ) : (
            <div className="space-y-3">
              <AuthNotice>
                You&apos;re signed in as <span className="font-medium">{me.user.email}</span>, but this invitation is for{" "}
                <span className="font-medium">{invite.email}</span>.
              </AuthNotice>
              <Button variant="outline" className="w-full" onClick={() => void logout()}>
                <XCircle className="h-4 w-4" /> Sign out & switch account
              </Button>
            </div>
          )}
        </div>
      )}
    </AuthShell>
  );
}
