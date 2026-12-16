"use client";

import * as React from "react";
import Link from "next/link";
import { usePathname, useRouter } from "next/navigation";
import { useQuery } from "@tanstack/react-query";
import { AnimatePresence, motion } from "framer-motion";
import {
  Bell,
  BookOpen,
  Building2,
  Check,
  ChevronsUpDown,
  FolderKanban,
  KeyRound,
  LayoutDashboard,
  Lock,
  LogOut,
  Menu,
  Moon,
  Plug,
  Plus,
  ScrollText,
  Settings,
  ShieldCheck,
  Sun,
  Terminal,
  Users,
  X,
} from "lucide-react";
import { Logo, LogoMark } from "@/components/logo";
import { CreateOrganizationDialog } from "@/features/organization/create-organization-dialog";
import { Avatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { apiFetch } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { useTheme } from "@/components/theme-provider";
import { cn, titleCase } from "@/lib/utils";

const DOCS_URL = "https://github.com/PorKeat/nexora/tree/main/docs";

interface NavItem {
  href: string;
  label: string;
  icon: React.ComponentType<{ className?: string }>;
  badge?: number;
  adminOnly?: boolean;
  exact?: boolean;
  match?: (pathname: string) => boolean;
}

function useNavItems(unreadCount: number): Array<{ heading: string; items: NavItem[] }> {
  return [
    {
      heading: "Workspace",
      items: [
        { href: "/app", label: "Overview", icon: LayoutDashboard, exact: true },
        { href: "/app/projects", label: "Projects", icon: FolderKanban, match: (p) => p.startsWith("/app/projects") },
        { href: "/app/team", label: "Team", icon: Users, match: (p) => p.startsWith("/app/team") },
        { href: "/app/access", label: "Access Control", icon: ShieldCheck, match: (p) => p.startsWith("/app/access") },
        { href: "/app/audit", label: "Audit Logs", icon: ScrollText, adminOnly: true, match: (p) => p.startsWith("/app/audit") },
        { href: "/app/notifications", label: "Notifications", icon: Bell, badge: unreadCount, match: (p) => p.startsWith("/app/notifications") },
        { href: "/app/tokens", label: "API Tokens", icon: KeyRound, match: (p) => p.startsWith("/app/tokens") },
        { href: "/app/integrations", label: "Integrations", icon: Plug, match: (p) => p.startsWith("/app/integrations") },
      ],
    },
    {
      heading: "Settings",
      items: [
        { href: "/app/organization", label: "Organization", icon: Building2, match: (p) => p.startsWith("/app/organization") },
        { href: "/app/security", label: "Security", icon: Lock, adminOnly: true, match: (p) => p.startsWith("/app/security") },
        { href: "/app/settings", label: "Personal", icon: Settings, match: (p) => p.startsWith("/app/settings") },
      ],
    },
  ];
}

function isActive(pathname: string, item: NavItem): boolean {
  if (item.exact) return pathname === item.href;
  if (item.match) return item.match(pathname);
  return pathname === item.href || pathname.startsWith(`${item.href}/`);
}

function SidebarContent({ onNavigate }: { onNavigate?: () => void }) {
  const pathname = usePathname();
  const router = useRouter();
  const { organizations, activeOrg, activeOrgId, setActiveOrgId } = useAuth();
  const [orgDialogOpen, setOrgDialogOpen] = React.useState(false);

  const unreadQuery = useQuery({
    queryKey: ["notifications-unread"],
    queryFn: () => apiFetch<{ count: number }>("/notifications/unread-count"),
    staleTime: 30_000,
  });
  const unread = unreadQuery.data?.count ?? 0;
  const nav = useNavItems(unread);
  const orgAdmin = activeOrg?.role === "OWNER" || activeOrg?.role === "ADMIN";

  async function switchOrg(orgId: string) {
    if (orgId === activeOrgId) return;
    setActiveOrgId(orgId);
    onNavigate?.();
    router.push("/app");
  }

  return (
    <div className="flex h-full flex-col">
      <div className="px-3 pb-2 pt-4">
        <div className="mb-1.5 px-2 text-[10px] font-semibold uppercase tracking-[0.12em] text-muted-foreground/70">
          Organization
        </div>
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              className="flex w-full items-center gap-2.5 rounded-md border border-sidebar-border bg-background/50 px-2.5 py-2 text-left transition-colors hover:bg-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              aria-label="Switch organization"
            >
              <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded border border-primary/20 bg-primary/15 text-[11px] font-semibold text-primary">
                {(activeOrg?.name ?? "N").slice(0, 1).toUpperCase()}
              </span>
              <span className="min-w-0 flex-1">
                <span className="block truncate text-[13px] font-medium leading-tight">{activeOrg?.name ?? "No organization"}</span>
                <span className="block truncate text-[11px] leading-tight text-muted-foreground">
                  {activeOrg ? titleCase(activeOrg.role) : "Create one to begin"}
                </span>
              </span>
              <ChevronsUpDown className="h-3.5 w-3.5 shrink-0 text-muted-foreground" aria-hidden />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="start" className="w-[224px]">
            <DropdownMenuLabel>Organizations</DropdownMenuLabel>
            {organizations.map((org) => (
              <DropdownMenuItem key={org.id} onSelect={() => void switchOrg(org.id)} className="cursor-pointer">
                <span className="flex h-5 w-5 items-center justify-center rounded bg-primary/15 text-[10px] font-semibold text-primary">
                  {org.name.slice(0, 1).toUpperCase()}
                </span>
                <span className="min-w-0 flex-1 truncate">{org.name}</span>
                {org.id === activeOrgId ? <Check className="h-3.5 w-3.5 text-primary" /> : null}
              </DropdownMenuItem>
            ))}
            <DropdownMenuSeparator />
            <DropdownMenuItem onSelect={() => setOrgDialogOpen(true)} className="cursor-pointer">
              <Plus /> Create organization
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>

      <nav className="flex-1 space-y-4 overflow-y-auto px-3 py-2" aria-label="Primary">
        {nav.map((section) => {
          const items = section.items.filter((item) => !item.adminOnly || orgAdmin);
          if (items.length === 0) return null;
          return (
            <div key={section.heading}>
              <div className="mb-1 px-2 text-[10px] font-semibold uppercase tracking-[0.12em] text-muted-foreground/70">
                {section.heading}
              </div>
              <ul className="space-y-px">
                {items.map((item) => {
                  const active = isActive(pathname, item);
                  const Icon = item.icon;
                  return (
                    <li key={item.href}>
                      <Link
                        href={item.href}
                        onClick={onNavigate}
                        aria-current={active ? "page" : undefined}
                        className={cn(
                          "group relative flex h-8 items-center gap-2.5 rounded-md px-2 text-[13px] font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                          active
                            ? "bg-accent text-foreground"
                            : "text-muted-foreground hover:bg-accent/60 hover:text-foreground",
                        )}
                      >
                        {active ? (
                          <motion.span
                            layoutId="sidebar-active"
                            className="absolute left-0 top-1.5 h-[calc(100%-12px)] w-[2px] rounded-r bg-primary"
                            transition={{ type: "spring", stiffness: 500, damping: 38 }}
                          />
                        ) : null}
                        <Icon className={cn("h-4 w-4 shrink-0", active ? "text-primary" : "text-muted-foreground group-hover:text-foreground")} />
                        <span className="flex-1 truncate">{item.label}</span>
                        {item.badge && item.badge > 0 ? (
                          <span className="ml-auto inline-flex h-[17px] min-w-[17px] items-center justify-center rounded bg-primary px-1 text-[10px] font-semibold leading-none text-primary-foreground">
                            {item.badge > 99 ? "99+" : item.badge}
                          </span>
                        ) : null}
                      </Link>
                    </li>
                  );
                })}
              </ul>
            </div>
          );
        })}
      </nav>

      <div className="border-t border-sidebar-border p-3">
        <Link
          href="/app/integrations"
          onClick={onNavigate}
          className="block rounded-md border border-sidebar-border bg-background/40 p-3 transition-colors hover:bg-accent/50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        >
          <div className="flex items-center gap-2 text-[12px] font-medium">
            <Terminal className="h-3.5 w-3.5 text-primary" /> Nexora CLI
          </div>
          <p className="mt-1 text-[11px] leading-relaxed text-muted-foreground">Sync your .env files from the terminal.</p>
          <code className="mt-2 block font-mono text-[11px] text-muted-foreground">$ nexora pull</code>
        </Link>
      </div>

      <CreateOrganizationDialog open={orgDialogOpen} onOpenChange={setOrgDialogOpen} />
    </div>
  );
}

function Topbar({ onOpenNav }: { onOpenNav: () => void }) {
  const { user, logout } = useAuth();
  const { theme, toggleTheme } = useTheme();

  return (
    <header className="sticky top-0 z-40 flex h-12 shrink-0 items-center border-b border-sidebar-border bg-sidebar">
      <div className="flex h-full items-center gap-2 px-4 lg:w-[236px] lg:border-r lg:border-sidebar-border lg:px-5">
        <Button variant="ghost" size="icon-sm" className="-ml-2 lg:hidden" onClick={onOpenNav} aria-label="Open navigation">
          <Menu className="h-[18px] w-[18px]" />
        </Button>
        <Logo href="/app" />
      </div>

      <div className="ml-auto flex h-full items-center gap-0.5 px-3 sm:px-4">
        <a
          href={DOCS_URL}
          target="_blank"
          rel="noreferrer"
          className="hidden h-8 items-center gap-1.5 rounded-md px-2.5 text-xs font-medium text-muted-foreground transition-colors hover:bg-accent hover:text-foreground sm:inline-flex"
        >
          <BookOpen className="h-3.5 w-3.5" /> Docs
        </a>
        <Button
          variant="ghost"
          size="icon-sm"
          onClick={toggleTheme}
          aria-label={theme === "dark" ? "Switch to light mode" : "Switch to dark mode"}
          title="Toggle theme"
        >
          {theme === "dark" ? <Sun /> : <Moon />}
        </Button>
        <div className="mx-1.5 hidden h-5 w-px bg-border sm:block" />
        <DropdownMenu>
          <DropdownMenuTrigger asChild>
            <button
              type="button"
              className="flex h-8 items-center gap-2 rounded-md px-1.5 text-left transition-colors hover:bg-accent focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
              aria-label="Account menu"
            >
              <Avatar name={user?.name ?? "User"} size="sm" />
              <span className="hidden max-w-[140px] truncate text-[13px] font-medium sm:inline">{user?.name ?? "Account"}</span>
              <ChevronsUpDown className="hidden h-3.5 w-3.5 text-muted-foreground sm:inline" aria-hidden />
            </button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" className="w-[220px]">
            <DropdownMenuLabel className="truncate text-[11px] font-normal">{user?.email}</DropdownMenuLabel>
            <DropdownMenuItem asChild className="cursor-pointer">
              <Link href="/app/settings">
                <Settings /> Personal settings
              </Link>
            </DropdownMenuItem>
            <DropdownMenuItem asChild className="cursor-pointer">
              <Link href="/app/security">
                <Lock /> Security settings
              </Link>
            </DropdownMenuItem>
            <DropdownMenuSeparator />
            <DropdownMenuItem destructive onSelect={() => void logout()} className="cursor-pointer">
              <LogOut /> Sign out
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </div>
    </header>
  );
}

export function DashboardShell({ children }: { children: React.ReactNode }) {
  const pathname = usePathname();
  const [mobileOpen, setMobileOpen] = React.useState(false);
  const { activeOrg, me } = useAuth();

  React.useEffect(() => {
    setMobileOpen(false);
  }, [pathname]);

  React.useEffect(() => {
    document.body.style.overflow = mobileOpen ? "hidden" : "";
    return () => {
      document.body.style.overflow = "";
    };
  }, [mobileOpen]);

  return (
    <div className="flex min-h-screen flex-col bg-background">
      <a
        href="#main-content"
        className="sr-only focus:not-sr-only focus:fixed focus:left-3 focus:top-3 focus:z-[60] focus:rounded-md focus:bg-primary focus:px-3 focus:py-2 focus:text-sm focus:font-medium focus:text-primary-foreground"
      >
        Skip to content
      </a>

      <Topbar onOpenNav={() => setMobileOpen(true)} />

      <div className="flex flex-1">
        <aside className="sticky top-12 hidden h-[calc(100vh-3rem)] w-[236px] shrink-0 border-r border-sidebar-border bg-sidebar lg:block">
          <SidebarContent />
        </aside>

        <AnimatePresence>
          {mobileOpen ? (
            <div className="fixed inset-0 z-50 lg:hidden" role="dialog" aria-modal="true" aria-label="Navigation">
              <motion.button
                type="button"
                aria-label="Close navigation"
                className="absolute inset-0 bg-black/70"
                initial={{ opacity: 0 }}
                animate={{ opacity: 1 }}
                exit={{ opacity: 0 }}
                onClick={() => setMobileOpen(false)}
              />
              <motion.div
                initial={{ x: -280 }}
                animate={{ x: 0 }}
                exit={{ x: -280 }}
                transition={{ type: "spring", stiffness: 420, damping: 38 }}
                className="absolute inset-y-0 left-0 w-[272px] border-r border-sidebar-border bg-sidebar shadow-xl"
              >
                <button
                  type="button"
                  onClick={() => setMobileOpen(false)}
                  className="absolute right-2 top-3 z-10 rounded-md p-1.5 text-muted-foreground hover:bg-accent hover:text-foreground"
                  aria-label="Close navigation"
                >
                  <X className="h-4 w-4" />
                </button>
                <SidebarContent onNavigate={() => setMobileOpen(false)} />
              </motion.div>
            </div>
          ) : null}
        </AnimatePresence>

        <div className="flex min-w-0 flex-1 flex-col">
          <main
            id="main-content"
            className="mx-auto w-full max-w-[1440px] flex-1 px-4 py-5 sm:px-6 lg:px-8 lg:py-7"
          >
            {activeOrg || me?.organizations.length ? (
              children
            ) : (
              <div className="flex min-h-[60vh] items-center justify-center">
                <div className="w-full max-w-md rounded-lg border bg-card p-8 text-center">
                  <div className="mx-auto mb-4 flex justify-center">
                    <LogoMark className="h-11 w-11 rounded-lg" />
                  </div>
                  <h1 className="text-base font-semibold tracking-tight">Create your first organization</h1>
                  <p className="mt-1.5 text-[13px] text-muted-foreground">
                    You&apos;re not a member of any organization yet. Create one to start managing projects and environments.
                  </p>
                  <div className="mt-5 flex justify-center">
                    <CreateOrganizationDialog
                      trigger={
                        <Button>
                          <Plus /> Create organization
                        </Button>
                      }
                    />
                  </div>
                </div>
              </div>
            )}
          </main>
        </div>
      </div>
    </div>
  );
}
