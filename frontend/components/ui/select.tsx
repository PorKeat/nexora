"use client";

import * as React from "react";
import * as SelectPrimitive from "@radix-ui/react-select";
import { Check, ChevronDown } from "lucide-react";
import { cn } from "@/lib/utils";

export interface SelectOption {
  value: string;
  label: string;
  disabled?: boolean;
}

export interface SelectProps {
  options: SelectOption[];
  value?: string;
  defaultValue?: string;
  onValueChange?: (value: string) => void;
  placeholder?: string;
  disabled?: boolean;
  id?: string;
  className?: string;
  contentClassName?: string;
  name?: string;
  "aria-label"?: string;
}

// Radix Select does not allow an empty string item value, so map "" to a sentinel.
const EMPTY_VALUE = "__empty__";
const toInternal = (value: string) => (value === "" ? EMPTY_VALUE : value);
const fromInternal = (value: string) => (value === EMPTY_VALUE ? "" : value);

/**
 * Custom styled dropdown built on Radix Select primitives — never renders a native <select>.
 * Keeps full keyboard navigation, typeahead, focus return and collision-aware positioning.
 */
export const Select = React.forwardRef<HTMLButtonElement, SelectProps>(function Select(
  { className, contentClassName, options, value, defaultValue, onValueChange, placeholder, disabled, id, name, "aria-label": ariaLabel },
  ref,
) {
  return (
    <SelectPrimitive.Root
      value={value !== undefined ? toInternal(value) : undefined}
      defaultValue={defaultValue !== undefined ? toInternal(defaultValue) : undefined}
      onValueChange={(next) => onValueChange?.(fromInternal(next))}
      disabled={disabled}
      name={name}
    >
      <SelectPrimitive.Trigger
        ref={ref}
        id={id}
        aria-label={ariaLabel}
        className={cn(
          "flex h-9 w-full items-center justify-between gap-2 whitespace-nowrap rounded-md border border-input bg-background py-1 pl-3 pr-2.5 text-left text-[13px] text-foreground shadow-[0_1px_2px_0_rgb(0_0_0/0.04)] transition-[border-color,box-shadow,background-color] duration-150 hover:border-border focus-visible:border-ring focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/25 disabled:cursor-not-allowed disabled:border-border/70 disabled:bg-muted/40 disabled:opacity-65 data-[placeholder]:text-muted-foreground [&>span]:truncate",
          className,
        )}
      >
        <SelectPrimitive.Value placeholder={placeholder} />
        <SelectPrimitive.Icon asChild>
          <ChevronDown className="h-4 w-4 shrink-0 text-muted-foreground" aria-hidden />
        </SelectPrimitive.Icon>
      </SelectPrimitive.Trigger>

      <SelectPrimitive.Portal>
        <SelectPrimitive.Content
          position="popper"
          sideOffset={6}
          collisionPadding={8}
          className={cn(
            "relative z-[80] max-h-80 max-w-[min(22rem,calc(100vw-2rem))] min-w-[var(--radix-select-trigger-width)] overflow-hidden rounded-lg border border-border/80 bg-popover text-popover-foreground shadow-[0_20px_48px_-18px_rgb(0_0_0/0.55)] data-[state=open]:animate-in data-[state=closed]:animate-out data-[state=closed]:fade-out-0 data-[state=open]:fade-in-0 data-[state=closed]:zoom-out-95 data-[state=open]:zoom-in-95 data-[side=bottom]:slide-in-from-top-1 data-[side=top]:slide-in-from-bottom-1",
            contentClassName,
          )}
        >
          <SelectPrimitive.Viewport className="max-h-80 overflow-y-auto p-1">
            {options.map((option) => (
              <SelectPrimitive.Item
                key={option.value}
                value={toInternal(option.value)}
                disabled={option.disabled}
                className="relative flex w-full cursor-pointer select-none items-center rounded-md py-2 pl-8 pr-2.5 text-[13px] leading-snug outline-none transition-colors data-[disabled]:pointer-events-none data-[highlighted]:bg-accent data-[highlighted]:text-accent-foreground data-[disabled]:opacity-45 data-[state=checked]:font-medium"
              >
                <span className="absolute left-2 flex h-3.5 w-3.5 items-center justify-center">
                  <SelectPrimitive.ItemIndicator>
                    <Check className="h-3.5 w-3.5 text-primary" />
                  </SelectPrimitive.ItemIndicator>
                </span>
                <SelectPrimitive.ItemText>{option.label}</SelectPrimitive.ItemText>
              </SelectPrimitive.Item>
            ))}
          </SelectPrimitive.Viewport>
        </SelectPrimitive.Content>
      </SelectPrimitive.Portal>
    </SelectPrimitive.Root>
  );
});
Select.displayName = "Select";
