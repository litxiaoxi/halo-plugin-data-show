import { ref } from "vue";
import { errorMessage, listGroups, type ShowGroup } from "@/api";

const groups = ref<ShowGroup[]>([]);
const loading = ref(false);
const error = ref("");
let loaded = false;
let inflight: Promise<void> | null = null;

function sortGroups(items: ShowGroup[]): ShowGroup[] {
  return [...items].sort(
    (left, right) =>
      (left.spec.order ?? 100) - (right.spec.order ?? 100) ||
      left.spec.displayName.localeCompare(right.spec.displayName, "zh-Hans-CN")
  );
}

async function refresh(): Promise<void> {
  if (inflight) {
    return inflight;
  }
  loading.value = true;
  error.value = "";
  inflight = (async () => {
    try {
      groups.value = sortGroups(await listGroups());
      loaded = true;
    } catch (e) {
      error.value = errorMessage(e);
      loaded = false;
    } finally {
      loading.value = false;
      inflight = null;
    }
  })();
  return inflight;
}

async function ensure(): Promise<void> {
  if (loaded) {
    return;
  }
  await refresh();
}

/**
 * Sorts group labels for the type list and the record type picker: managed
 * groups follow their `order`, unmanaged names after them, ungrouped last.
 * Empty/unknown labels never sort before a managed group.
 */
export function compareGroupNames(
  left: string,
  right: string,
  items: ShowGroup[]
): number {
  if (left === right) {
    return 0;
  }
  if (!left) {
    return 1;
  }
  if (!right) {
    return -1;
  }
  const orderOf = (name: string): number => {
    const group = items.find((item) => item.spec.displayName === name);
    return group?.spec.order ?? 10000;
  };
  return orderOf(left) - orderOf(right) || left.localeCompare(right, "zh-Hans-CN");
}

export function useShowDataGroups() {
  return { groups, loading, error, refresh, ensure };
}