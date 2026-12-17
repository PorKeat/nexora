"use client";

import * as React from "react";
import Link from "next/link";
import { Download, KeyRound, LogIn, Monitor, ShieldCheck, Terminal } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { CopyButton } from "@/components/ui/copy-button";
import { cn } from "@/lib/utils";

function IconBox({ children }: { children: React.ReactNode }) {
  return (
    <span className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-border bg-muted/40 text-primary">
      {children}
    </span>
  );
}

function CodeBlock({ title, code, prompts = false }: { title: string; code: string; prompts?: boolean }) {
  const lines = code.split("\n");
  return (
    <div className="min-w-0 overflow-hidden rounded-lg border border-border/80 bg-[#0b0b0e] shadow-[0_1px_2px_0_rgb(0_0_0/0.04)]">
      <div className="flex items-center justify-between border-b border-white/[0.07] px-3 py-2">
        <span className="flex items-center gap-1.5 font-mono text-[10px] uppercase tracking-[0.12em] text-neutral-500">
          <Terminal className="h-3 w-3" /> {title}
        </span>
        <CopyButton
          value={code}
          variant="ghost"
          size="icon-sm"
          label={`Copy ${title}`}
          toastLabel="Copied"
          className="h-6 w-6 text-neutral-400 hover:bg-white/10 hover:text-white"
        />
      </div>
      <pre className="overflow-x-auto px-3.5 py-3 font-mono text-[12px] leading-[1.7] text-neutral-200">
        <code>
          {lines.map((line, index) => (
            <React.Fragment key={index}>
              {index > 0 ? "\n" : null}
              {prompts && line.trim() !== "" && !line.trimStart().startsWith("#") ? (
                <span className="select-none text-neutral-600">$ </span>
              ) : null}
              {line}
            </React.Fragment>
          ))}
        </code>
      </pre>
    </div>
  );
}

const COMMANDS: Array<{ command: string; description: string }> = [
  { command: "nexora list", description: "List accessible projects and environments." },
  { command: "nexora init --project <project> --env <env>", description: "Bind this folder to an environment." },
  { command: "nexora status", description: "Check local and remote sync state." },
  { command: "nexora pull", description: "Download environment values into .env." },
  { command: "nexora diff", description: "Compare local .env with remote. Secrets stay masked." },
  { command: "nexora merge", description: "Merge local .env with remote and resolve conflicts." },
  { command: "nexora compare --from staging --to production", description: "Compare two environments. Secrets stay masked." },
  { command: "nexora push --message \"Update config\"", description: "Send local changes to the environment." },
  { command: "nexora run -- npm start", description: "Run a command with remote variables." },
  { command: "nexora whoami", description: "Show the current token, scopes, and bindings." },
];

export default function CliPage() {
  const [origin, setOrigin] = React.useState("https://nexora.example.com");
  const [os, setOs] = React.useState<"unix" | "windows">("unix");

  React.useEffect(() => {
    setOrigin(window.location.origin);
  }, []);

  const installCommand = os === "windows"
    ? `git clone https://github.com/PorKeat/nexora.git
cd nexora\\cli
mkdir bin
go build -o bin\\nexora.exe .\\cmd\\nexora
# Add cli\\bin to your PATH, then:
nexora --version`
    : `git clone https://github.com/PorKeat/nexora.git
cd nexora/cli
make build
sudo install -m 0755 bin/nexora /usr/local/bin/nexora
nexora --version`;

  const loginCommand = `nexora login --api-url ${origin}
nexora whoami`;
  const tokenCommand = `export NEXORA_API_URL=${origin}
export NEXORA_TOKEN=nexora_...
nexora list`;

  return (
    <div className="space-y-4">
      <PageHeader
        title="CLI"
        description="Install the Nexora CLI and manage environments from your terminal."
        actions={
          <Button asChild variant="outline" size="sm">
            <Link href="/app/tokens"><KeyRound /> API Tokens</Link>
          </Button>
        }
      />

      <Card>
        <CardHeader className="flex-col gap-3 space-y-0 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-3">
            <IconBox><Download className="h-4 w-4" /></IconBox>
            <div>
              <CardTitle>1. Install</CardTitle>
              <CardDescription className="mt-0.5">Requires Go 1.24+ and Git.</CardDescription>
            </div>
          </div>
          <div className="inline-flex self-start rounded-lg border bg-muted/40 p-0.5 sm:self-auto" role="group" aria-label="Choose operating system">
            {([
              { value: "unix", label: "macOS / Linux", icon: Terminal },
              { value: "windows", label: "Windows", icon: Monitor },
            ] as const).map((option) => {
              const Icon = option.icon;
              return (
                <button
                  key={option.value}
                  type="button"
                  onClick={() => setOs(option.value)}
                  aria-pressed={os === option.value}
                  className={cn(
                    "inline-flex h-7 items-center gap-1.5 rounded-md px-2.5 text-[11.5px] font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                    os === option.value ? "bg-background text-foreground shadow-sm" : "text-muted-foreground hover:text-foreground",
                  )}
                >
                  <Icon className="h-3 w-3" /> {option.label}
                </button>
              );
            })}
          </div>
        </CardHeader>
        <CardContent className="space-y-3">
          <CodeBlock title={os === "windows" ? "PowerShell" : "Terminal"} code={installCommand} prompts={os === "unix"} />
          <div className="space-y-1 text-[11px] leading-relaxed text-muted-foreground">
            {os === "unix" ? (
              <p>
                No <code className="font-mono text-foreground/80">make</code>? Run{" "}
                <code className="break-words font-mono text-foreground/80">mkdir -p bin &amp;&amp; CGO_ENABLED=0 go build -o bin/nexora ./cmd/nexora</code>
              </p>
            ) : (
              <p>Add <code className="font-mono text-foreground/80">cli\bin</code> to your PATH to run <code className="font-mono text-foreground/80">nexora</code> anywhere.</p>
            )}
            <p>
              All platforms: <code className="font-mono text-foreground/80">make cross</code> → <code className="font-mono text-foreground/80">cli/dist/</code>
            </p>
          </div>
        </CardContent>
      </Card>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="flex min-w-0 flex-col">
          <CardHeader>
            <div className="flex items-center gap-3">
              <IconBox><LogIn className="h-4 w-4" /></IconBox>
              <div>
                <CardTitle>2. Sign in</CardTitle>
                <CardDescription className="mt-0.5">Interactive login with password and MFA.</CardDescription>
              </div>
            </div>
          </CardHeader>
          <CardContent className="space-y-3">
            <CodeBlock title="Terminal" code={loginCommand} prompts />
            <p className="text-[11px] text-muted-foreground">Stores a revocable CLI token locally with 0600 permissions.</p>
          </CardContent>
        </Card>

        <Card className="flex min-w-0 flex-col">
          <CardHeader>
            <div className="flex items-center gap-3">
              <IconBox><KeyRound className="h-4 w-4" /></IconBox>
              <div>
                <CardTitle>Or use an API token</CardTitle>
                <CardDescription className="mt-0.5">For CI and scripts. Keep it in a secret store.</CardDescription>
              </div>
            </div>
          </CardHeader>
          <CardContent className="space-y-3">
            <CodeBlock title="Environment" code={tokenCommand} />
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="text-[11px] text-muted-foreground">Use <code className="font-mono text-foreground/80">sync:read</code> for read-only access.</p>
              <Button asChild variant="outline" size="sm">
                <Link href="/app/tokens"><KeyRound /> Create token</Link>
              </Button>
            </div>
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader className="flex-row items-center justify-between gap-3 space-y-0 border-b">
          <div className="flex items-center gap-3">
            <IconBox><Terminal className="h-4 w-4" /></IconBox>
            <div>
              <CardTitle>Command reference</CardTitle>
              <CardDescription className="mt-0.5">Everyday commands. Run <code className="font-mono text-foreground/80">nexora &lt;command&gt; --help</code> for flags.</CardDescription>
            </div>
          </div>
        </CardHeader>
        <CardContent className="p-0">
          <div className="grid sm:grid-cols-2">
            {COMMANDS.map((item, index) => {
              const isLast = index === COMMANDS.length - 1;
              const isLastRow = index >= COMMANDS.length - 2;
              return (
                <div
                  key={item.command}
                  className={cn(
                    "group flex items-start gap-2 px-4 py-3.5 transition-colors hover:bg-muted/25",
                    !isLast && "border-b border-border/60",
                    isLastRow && "sm:border-b-0",
                    index % 2 === 0 && "sm:border-r sm:border-border/60",
                  )}
                >
                  <div className="min-w-0 flex-1">
                    <code className="block whitespace-pre-wrap break-words font-mono text-[12px] font-medium leading-relaxed text-foreground">
                      {item.command}
                    </code>
                    <p className="mt-1.5 text-[11.5px] leading-relaxed text-muted-foreground">{item.description}</p>
                  </div>
                  <CopyButton
                    value={item.command}
                    variant="ghost"
                    size="icon-sm"
                    label={`Copy ${item.command}`}
                    toastLabel="Command copied"
                    className="h-7 w-7 shrink-0 text-muted-foreground opacity-60 transition-opacity hover:opacity-100 group-hover:opacity-100"
                  />
                </div>
              );
            })}
          </div>
        </CardContent>
      </Card>

      <p className="flex items-start gap-2 text-[11px] leading-relaxed text-muted-foreground">
        <ShieldCheck className="mt-0.5 h-3.5 w-3.5 shrink-0 text-primary" />
        Keep tokens and .env files out of Git. Tokens are stored hashed and can be revoked anytime.
      </p>
    </div>
  );
}
