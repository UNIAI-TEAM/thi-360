import type { ChoiceGroup } from "./types";

function lowSubsetAllocations(k: number, lowCount: number, high: number, low: number): number[][] {
  const out: number[][] = [];
  const chosen: number[] = [];
  const visit = (start: number) => {
    if (chosen.length === lowCount) {
      const counts = Array.from({ length: k }, () => high);
      for (const index of chosen) counts[index] = low;
      out.push(counts);
      return;
    }
    for (let index = start; index <= k - (lowCount - chosen.length); index += 1) {
      chosen.push(index);
      visit(index + 1);
      chosen.pop();
    }
  };
  visit(0);
  return out;
}

export function allocateSubjectCounts(
  groups: readonly (ChoiceGroup | null)[],
  countsByPick: readonly number[],
): number[][] {
  const picked = groups.length;
  const ungrouped = groups.filter((group) => group === null).length;
  if (picked === 0 || countsByPick.length !== picked || (ungrouped > 0 && ungrouped < picked)) return [];
  const high = Math.max(...countsByPick);
  const low = Math.min(...countsByPick);
  if (high === low) return [groups.map(() => high)];
  if (high - low > 1) return [];
  const lowCount = countsByPick.filter((count) => count === low).length;
  const natural = groups.filter((group) => group === "NATURAL").length;
  const social = picked - ungrouped - natural;

  if (natural > 0 && social > 0 && natural !== social && Math.min(natural, social) === lowCount) {
    const minority: ChoiceGroup = natural < social ? "NATURAL" : "SOCIAL";
    return [groups.map((group) => (group === minority ? low : high))];
  }
  return lowSubsetAllocations(picked, lowCount, high, low);
}
