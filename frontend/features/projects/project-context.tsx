"use client";

import * as React from "react";
import type { ProjectDetail } from "@/types/api";

interface ProjectContextValue {
  project: ProjectDetail;
  projectId: string;
}

const ProjectContext = React.createContext<ProjectContextValue | null>(null);

export function ProjectProvider({
  project,
  projectId,
  children,
}: {
  project: ProjectDetail;
  projectId: string;
  children: React.ReactNode;
}) {
  const value = React.useMemo(() => ({ project, projectId }), [project, projectId]);
  return <ProjectContext.Provider value={value}>{children}</ProjectContext.Provider>;
}

export function useProject(): ProjectContextValue {
  const context = React.useContext(ProjectContext);
  if (!context) throw new Error("useProject must be used within the project layout");
  return context;
}
