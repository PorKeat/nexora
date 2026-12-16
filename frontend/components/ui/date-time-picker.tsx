"use client";

import * as React from "react";
import * as PopoverPrimitive from "@radix-ui/react-popover";
import { CalendarDays, ChevronLeft, ChevronRight } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn, formatDate } from "@/lib/utils";

const WEEKDAYS = ["Su", "Mo", "Tu", "We", "Th", "Fr", "Sa"];
const MONTHS = [
  "January", "February", "March", "April", "May", "June",
  "July", "August", "September", "October", "November", "December",
];

function pad(value: number): string {
  return String(value).padStart(2, "0");
}

function parseValue(value: string): Date | null {
  if (!value) return null;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? null : date;
}

/** Format in the same local `YYYY-MM-DDTHH:mm` shape the dialog forms already use. */
function toValue(date: Date): string {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
}

export function DateTimePicker({
  id,
  value,
  onChange,
  placeholder = "Set date & time",
  disabled = false,
}: {
  id?: string;
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  disabled?: boolean;
}) {
  const date = parseValue(value);
  const [open, setOpen] = React.useState(false);
  const initial = date ?? new Date();
  const [viewMonth, setViewMonth] = React.useState(() => new Date(initial.getFullYear(), initial.getMonth(), 1));
  const [hourText, setHourText] = React.useState(date ? pad(date.getHours()) : "");
  const [minuteText, setMinuteText] = React.useState(date ? pad(date.getMinutes()) : "");

  function syncFromValue(nextValue: string) {
    const next = parseValue(nextValue);
    setHourText(next ? pad(next.getHours()) : "");
    setMinuteText(next ? pad(next.getMinutes()) : "");
    if (next) setViewMonth(new Date(next.getFullYear(), next.getMonth(), 1));
  }

  function handleOpenChange(next: boolean) {
    setOpen(next);
    if (next) syncFromValue(value);
  }

  const year = viewMonth.getFullYear();
  const month = viewMonth.getMonth();
  const daysInMonth = new Date(year, month + 1, 0).getDate();
  const leadingBlanks = new Date(year, month, 1).getDay();
  const today = new Date();
  const isCurrentMonth = today.getFullYear() === year && today.getMonth() === month;

  function shiftMonth(delta: number) {
    setViewMonth(new Date(year, month + delta, 1));
  }

  function selectDay(day: number) {
    const base = parseValue(value) ?? new Date(year, month, day, 9, 0);
    const next = new Date(year, month, day, base.getHours(), base.getMinutes());
    setHourText(pad(next.getHours()));
    setMinuteText(pad(next.getMinutes()));
    onChange(toValue(next));
  }

  function applyTime(nextHour: string, nextMinute: string) {
    setHourText(nextHour);
    setMinuteText(nextMinute);
    const current = parseValue(value);
    if (!current) return;
    const hour = Number(nextHour);
    const minute = Number(nextMinute);
    if (nextHour === "" || nextMinute === "" || Number.isNaN(hour) || Number.isNaN(minute)) return;
    if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return;
    const next = new Date(current);
    next.setHours(hour, minute, 0, 0);
    onChange(toValue(next));
  }

  return (
    <PopoverPrimitive.Root open={open} onOpenChange={handleOpenChange}>
      <PopoverPrimitive.Trigger asChild>
        <button
          type="button"
          id={id}
          disabled={disabled}
          className={cn(
            "flex h-9 w-full items-center justify-between gap-2 rounded-md border border-input bg-background px-3 py-1 text-left text-[13px] text-foreground shadow-[0_1px_2px_0_rgb(0_0_0/0.04)] transition-[border-color,box-shadow,background-color] duration-150 hover:border-border focus-visible:border-ring focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/25 disabled:cursor-not-allowed disabled:border-border/70 disabled:bg-muted/40 disabled:opacity-65",
            !date && "text-muted-foreground",
          )}
        >
          <span className="truncate">{date ? formatDate(date.toISOString(), true) : placeholder}</span>
          <CalendarDays className="h-3.5 w-3.5 shrink-0 text-muted-foreground" aria-hidden />
        </button>
      </PopoverPrimitive.Trigger>
      <PopoverPrimitive.Portal>
        <PopoverPrimitive.Content
          align="start"
          sideOffset={6}
          collisionPadding={8}
          className="z-[80] w-[296px] rounded-xl border border-border/80 bg-popover p-3 text-popover-foreground shadow-[0_20px_48px_-18px_rgb(0_0_0/0.55)] outline-none data-[state=open]:animate-in data-[state=closed]:animate-out data-[state=closed]:fade-out-0 data-[state=open]:fade-in-0 data-[state=closed]:zoom-out-95 data-[state=open]:zoom-in-95"
        >
          <div className="mb-2 flex items-center justify-between">
            <Button type="button" variant="ghost" size="icon-sm" onClick={() => shiftMonth(-1)} aria-label="Previous month">
              <ChevronLeft />
            </Button>
            <div className="text-[13px] font-semibold tracking-tight">{MONTHS[month]} {year}</div>
            <Button type="button" variant="ghost" size="icon-sm" onClick={() => shiftMonth(1)} aria-label="Next month">
              <ChevronRight />
            </Button>
          </div>

          <div className="grid grid-cols-7 gap-0.5 text-center text-[10.5px] text-muted-foreground">
            {WEEKDAYS.map((weekday) => (
              <div key={weekday} className="py-1 font-medium">{weekday}</div>
            ))}
            {Array.from({ length: leadingBlanks }).map((_, index) => <div key={`blank-${index}`} />)}
            {Array.from({ length: daysInMonth }).map((_, index) => {
              const day = index + 1;
              const selected = !!date && date.getFullYear() === year && date.getMonth() === month && date.getDate() === day;
              const isToday = isCurrentMonth && today.getDate() === day;
              return (
                <button
                  key={day}
                  type="button"
                  onClick={() => selectDay(day)}
                  aria-label={`Select ${MONTHS[month]} ${day}, ${year}`}
                  aria-pressed={selected}
                  className={cn(
                    "flex h-8 w-8 items-center justify-center justify-self-center rounded-md text-[12px] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring",
                    selected
                      ? "bg-primary font-semibold text-primary-foreground hover:bg-primary/90"
                      : isToday
                        ? "border border-primary/40 text-primary hover:bg-accent"
                        : "text-foreground hover:bg-accent",
                  )}
                >
                  {day}
                </button>
              );
            })}
          </div>

          <div className="mt-3 flex items-center gap-2 border-t border-border/70 pt-3">
            <span className="text-[11px] text-muted-foreground">Time</span>
            <input
              aria-label="Hour"
              inputMode="numeric"
              maxLength={2}
              disabled={!date}
              value={hourText}
              placeholder="--"
              onChange={(event) => applyTime(event.target.value.replace(/\D/g, "").slice(0, 2), minuteText)}
              onBlur={() => {
                const current = parseValue(value);
                setHourText(current ? pad(current.getHours()) : "");
              }}
              onFocus={(event) => event.currentTarget.select()}
              className="h-8 w-11 rounded-md border border-input bg-background text-center font-mono text-xs text-foreground transition-colors placeholder:text-muted-foreground/60 focus-visible:border-ring focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50"
            />
            <span className="text-xs text-muted-foreground">:</span>
            <input
              aria-label="Minute"
              inputMode="numeric"
              maxLength={2}
              disabled={!date}
              value={minuteText}
              placeholder="--"
              onChange={(event) => applyTime(hourText, event.target.value.replace(/\D/g, "").slice(0, 2))}
              onBlur={() => {
                const current = parseValue(value);
                setMinuteText(current ? pad(current.getMinutes()) : "");
              }}
              onFocus={(event) => event.currentTarget.select()}
              className="h-8 w-11 rounded-md border border-input bg-background text-center font-mono text-xs text-foreground transition-colors placeholder:text-muted-foreground/60 focus-visible:border-ring focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring disabled:cursor-not-allowed disabled:opacity-50"
            />
            <button
              type="button"
              onClick={() => { setHourText(""); setMinuteText(""); onChange(""); }}
              disabled={!date}
              className="ml-auto rounded px-1.5 py-1 text-[11px] text-muted-foreground transition-colors hover:text-foreground disabled:pointer-events-none disabled:opacity-40"
            >
              Clear
            </button>
          </div>

          <div className="mt-3 flex justify-end">
            <Button type="button" size="sm" className="h-7 text-xs" onClick={() => setOpen(false)}>Done</Button>
          </div>
        </PopoverPrimitive.Content>
      </PopoverPrimitive.Portal>
    </PopoverPrimitive.Root>
  );
}
