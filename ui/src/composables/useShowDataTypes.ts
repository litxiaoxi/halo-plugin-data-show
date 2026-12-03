import { ref } from "vue";
import { errorMessage, listTypes, type ShowType } from "@/api";

const types = ref<ShowType[]>([]);
const loading = ref(false);
const error = ref("");
let loaded = false;
let inflight: Promise<void> | null = null;

async function refresh(): Promise<void> {
  if (inflight) {
    return inflight;
  }
  loading.value = true;
  error.value = "";
  inflight = (async () => {
    try {
      const items = await listTypes();
      types.value = items.sort((left, right) =>
        (left.metadata.creationTimestamp ?? "").localeCompare(
          right.metadata.creationTimestamp ?? ""
        )
      );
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

export function useShowDataTypes() {
  return { types, loading, error, refresh, ensure };
}