import { cn, focusRing } from "@thi360/ui";

export function StudentStateFilter<T extends string>({label,options,value,onChange}:{
  label:string; options:ReadonlyArray<{value:T;label:string;count?:number}>; value:T; onChange:(v:T)=>void;
}) {
  return <div role="group" aria-label={label} className="flex flex-wrap gap-1.5">
    {options.map(option=><button key={option.value} type="button" aria-pressed={value===option.value} onClick={()=>onChange(option.value)}
      className={cn("inline-flex min-h-10 items-center gap-2 rounded-full border px-3 text-caption font-semibold transition-[background-color,border-color,color] duration-(--duration-fast) ease-(--ease-out) motion-reduce:transition-none pointer-coarse:min-h-11",
        value===option.value?"border-primary-fill bg-primary-fill text-on-primary":"border-border bg-surface text-text-secondary hover:bg-subtle",focusRing)}>
      {option.label}{option.count!==undefined&&<span className="tabular-nums">{option.count}</span>}
    </button>)}
  </div>;
}
