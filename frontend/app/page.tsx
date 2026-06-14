import { LandingPage } from "@/features/landing/landing-page";

// The landing header adapts to an existing session, so render it per request instead of statically.
export const dynamic = "force-dynamic";

export default function HomePage() {
  return <LandingPage />;
}
