"use client";

import * as React from "react";
import { usePathname } from "next/navigation";
import { useQueryClient } from "@tanstack/react-query";
import { toast } from "sonner";
import { useAuth } from "@/lib/auth";

interface RealtimeEventPayload {
  type?: string;
  environmentId?: string;
  version?: number;
  action?: string;
  actorId?: string;
  actorName?: string;
  occurredAt?: string;
}

const ENVIRONMENT_QUERY_KEYS = [
  "variables",
  "environment",
  "versions",
  "version-detail",
  "variable-history",
  "project",
  "projects",
  "dashboard",
  "compare",
  "project-activity",
  "access-overview",
  "env-access",
];

export function RealtimeListener() {
  const queryClient = useQueryClient();
  const pathname = usePathname();
  const { user } = useAuth();
  const userId = user?.id;
  const pathnameRef = React.useRef(pathname);

  React.useEffect(() => {
    pathnameRef.current = pathname;
  }, [pathname]);

  React.useEffect(() => {
    if (!userId || typeof window === "undefined" || typeof EventSource === "undefined") {
      return;
    }
    let openedBefore = false;
    const invalidateEnvironmentData = () => {
      for (const queryKey of ENVIRONMENT_QUERY_KEYS) {
        void queryClient.invalidateQueries({ queryKey: [queryKey] });
      }
    };
    const source = new EventSource("/api/v1/events");
    source.onopen = () => {
      if (openedBefore) {
        // Catch up after a dropped connection.
        invalidateEnvironmentData();
        void queryClient.invalidateQueries({ queryKey: ["notifications-unread"] });
        void queryClient.invalidateQueries({ queryKey: ["notifications"] });
      }
      openedBefore = true;
    };
    source.onmessage = (message) => {
      let event: RealtimeEventPayload;
      try {
        event = JSON.parse(message.data) as RealtimeEventPayload;
      } catch {
        return;
      }
      if (event.type === "environment.changed") {
        invalidateEnvironmentData();
        if (
          event.environmentId
          && pathnameRef.current.includes(event.environmentId)
          && event.actorId !== userId
        ) {
          toast.info(`${event.actorName ?? "Someone"} updated this environment`, {
            id: `environment-live-${event.environmentId}`,
          });
        }
      } else if (event.type === "notification.created") {
        void queryClient.invalidateQueries({ queryKey: ["notifications-unread"] });
        void queryClient.invalidateQueries({ queryKey: ["notifications"] });
      }
    };
    return () => {
      source.close();
    };
  }, [userId, queryClient]);

  return null;
}
