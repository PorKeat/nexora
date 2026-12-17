"use client";

import * as React from "react";
import Link from "next/link";
import { KeyRound, Monitor, ShieldCheck, Terminal } from "lucide-react";
import { PageHeader } from "@/components/layout/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { CopyButton } from "@/components/ui/copy-button";
import { cn } from "@/lib/utils";

function CodeBlock({ title, code }: { title: string; code: string }) {
  return (
    <div className="min-w-0 overflow-hidden rounded-lg border border-border/80 bg-[#0b0b0e]">
      <div className="flex items-center justify-between border-b border-white/10 px-3 py-1.5">
        <span className="font-mono text-[10px] uppercase tracking-[0.12em] text-neutral-500">{title}</span>
        <CopyButton
          value={code}
          variant="ghost"
          size="icon-sm"
          label={`Copy ${title}`}
          toastLabel="Copied"
          className="h-6 w-6 text-neutral-400 hover:bg-white/10 hover:text-white"
        />
      </div>
      <pre className="overflow-x-auto p-3 font-mono text-[12px] leading-relaxed text-neutral-200">
        <code>{code}</code>
      </pre>
    </div>
  );
}

const COMMANDS: Array<{ command: string; description: string }> = [
  { command: "nexora list", description: "List accessible projects and environments." },
  { command: "nexora init --project <project> --env <environment>", description: "Bind this folder to an environment." },
  { command: "nexora status", description: "Check local and remote sync state." },
  { command: "nexora pull", description: "Download environment values into .env." },
  { command: "nexora diff", description: "Compare local .env with remote. Secrets stay masked." },
  { command: "nexora compare --project <project> --from staging --to production", description: "Compare two remote environments. Secrets stay masked." },
  { command: "nexora push --message \"Update config\"", description: "Send local changes to the environment." },
  { command: "nexora run -- npm start", description: "Run a command with remote variables." },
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

  const loginCommand = `nexora login --api-url ${origin}`;
  const tokenCommand = `export NEXORA_API_URL=${origin}
export NEXORA_TOKEN=nexora_...
nexora list`;

  return (
    <div className="mx-auto max-w-4xl space-y-4">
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
        <CardHeader className="flex-col gap-3 space-y-0 sm:flex-row sm:items-start sm:justify-between">
          <div>
            <CardTitle>1. Install</CardTitle>
            <CardDescription>Requires Go 1.24+ and Git.</CardDescription>
          </div>
          <div className="inline-flex shrink-0 self-start rounded-md border bg-muted/40 p-0.5" role="group" aria-label="Choose operating system">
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
                    "inline-flex items-center gap-1.5 rounded px-2.5 py-1 text-[11px] font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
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
          <CodeBlock title={os === "windows" ? "PowerShell" : "Terminal"} code={installCommand} />
          <p className="text-[11px] leading-relaxed text-muted-foreground">
            {os === "unix" ? (
              <>No <code className="font-mono">make</code>? Run <code className="font-mono">mkdir -p bin &amp;&amp; CGO_ENABLED=0 go build -trimpath -o bin/nexora ./cmd/nexora</code>. </>
            ) : null}
            Cross-compile static binaries for every platform with <code className="font-mono">make cross</code> into <code className="font-mono">cli/dist/</code>.
          </p>
        </CardContent>
      </Card>

      <div className="grid gap-4 lg:grid-cols-2">
        <Card className="min-w-0">
          <CardHeader>
            <CardTitle>2. Sign in</CardTitle>
            <CardDescription>Interactive login with password and MFA.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            <CodeBlock title="Terminal" code={loginCommand} />
            <p className="text-[11px] text-muted-foreground">Stores a revocable CLI token locally with 0600 permissions.</p>
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader>
            <CardTitle>Or use an API token</CardTitle>
            <CardDescription>For CI or scripts. Keep it in a secret store.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            <CodeBlock title="Environment" code={tokenCommand} />
            <div className="flex flex-wrap items-center justify-between gap-2">
              <p className="text-[11px] text-muted-foreground">Use <code className="font-mono">sync:read</code> for read-only access.</p>
              <Button asChild variant="outline" size="sm">
                <Link href="/app/tokens"><KeyRound /> Create API token</Link>
              </Button>
            </div>
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader className="flex-row items-center justify-between space-y-0">
          <div>
            <CardTitle>Common commands</CardTitle>
            <CardDescription>Run <code className="font-mono">nexora &lt;command&gt; --help</code> for flags.</CardDescription>
          </div>
          <Terminal className="h-4 w-4 shrink-0 text-muted-foreground" />
        </CardHeader>
        <CardContent className="p-0">
          <div className="divide-y border-t">
            {COMMANDS.map((item) => (
              <div key={item.command} className="flex items-start gap-3 px-4 py-2.5">
                <div className="min-w-0 flex-1">
                  <code className="block overflow-x-auto whitespace-nowrap rounded-md border bg-muted/40 px-2.5 py-1.5 font-mono text-[11.5px] text-foreground">
                    {item.command}
                  </code>
                  <p className="mt-1.5 text-[11px] text-muted-foreground sm:hidden">{item.description}</p>
                </div>
                <span className="hidden w-[230px] shrink-0 pt-1.5 text-[11px] text-muted-foreground sm:block">{item.description}</span>
                <CopyButton value={item.command} variant="ghost" size="icon-sm" label={`Copy ${item.command}`} toastLabel="Command copied" className="mt-0.5 shrink-0" />
              </div>
            ))}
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
