<script lang="ts" setup>
import { computed, onMounted, ref, watch } from "vue";
import {
  errorMessage,
  listRecords,
  type FieldDef,
  type ShowRecord,
} from "@/api";

const props = defineProps<{
  field: FieldDef;
  modelValue?: string;
}>();

const emit = defineEmits<{ "update:modelValue": [value: string] }>();

const records = ref<ShowRecord[]>([]);
const loading = ref(false);
const error = ref("");
let loadSeq = 0;

const separator = computed(() => props.field.listSeparator || "|");
const multiple = computed(() => Boolean(props.field.multiple));

const options = computed(() =>
  records.value.map((record) => {
    const label =
      record.spec.data?.[props.field.refDisplayField || "title"] ||
      record.metadata.name;
    return {
      name: record.metadata.name,
      label: record.spec.enabled === false ? `${label}（已停用）` : label,
    };
  })
);

const selected = computed(() => {
  if (!props.modelValue) {
    return [];
  }
  return multiple.value
    ? props.modelValue
        .split(separator.value)
        .map((item) => item.trim())
        .filter((item) => item.length > 0)
    : [props.modelValue.trim()];
});

const missing = computed(() => {
  const names = new Set(options.value.map((option) => option.name));
  return selected.value.filter((name) => !names.has(name));
});

const singleOptions = computed(() => {
  const list = [{ name: "", label: "未选择" }, ...options.value];
  if (
    props.modelValue &&
    !options.value.some((option) => option.name === props.modelValue)
  ) {
    list.push({ name: props.modelValue, label: `${props.modelValue}（引用已失效）` });
  }
  return list;
});

async function load() {
  const seq = ++loadSeq;
  const slug = props.field.refTypeSlug;
  if (!slug) {
    records.value = [];
    loading.value = false;
    return;
  }
  loading.value = true;
  error.value = "";
  try {
    const items = await listRecords(slug);
    if (seq !== loadSeq) {
      return;
    }
    records.value = [...items].sort(
      (left, right) =>
        (left.spec.weight ?? 100) - (right.spec.weight ?? 100) ||
        left.metadata.name.localeCompare(right.metadata.name)
    );
  } catch (e) {
    if (seq === loadSeq) {
      error.value = errorMessage(e);
    }
  } finally {
    if (seq === loadSeq) {
      loading.value = false;
    }
  }
}

function onSingle(event: Event) {
  emit("update:modelValue", (event.target as HTMLSelectElement).value);
}

function toggle(name: string) {
  const next = new Set(selected.value);
  if (next.has(name)) {
    next.delete(name);
  } else {
    next.add(name);
  }
  emit("update:modelValue", Array.from(next).join(separator.value));
}

onMounted(load);
watch(() => props.field.refTypeSlug, load);
</script>

<template>
  <div class="sd-reference">
    <div v-if="loading" class="sd-reference__hint">加载中…</div>
    <div v-else-if="error" class="sd-reference__hint sd-reference__hint--error">
      {{ error }}
    </div>
    <div v-else-if="options.length === 0 && !modelValue" class="sd-reference__hint">
      目标类型「{{ field.refTypeSlug }}」下暂无记录，可先到「数据条目」新建。
    </div>

    <select
      v-else-if="!multiple"
      class="sd-select"
      :value="modelValue || ''"
      @change="onSingle"
    >
      <option v-for="option in singleOptions" :key="option.name" :value="option.name">
        {{ option.label }}
      </option>
    </select>

    <div v-else-if="options.length > 0" class="sd-reference__list">
      <label
        v-for="option in options"
        :key="option.name"
        class="sd-reference__option"
      >
        <input
          type="checkbox"
          :checked="selected.includes(option.name)"
          @change="toggle(option.name)"
        />
        <span>{{ option.label }}</span>
        <span class="sd-reference__id sd-mono">{{ option.name }}</span>
      </label>
    </div>

    <div
      v-if="!loading && !error && missing.length > 0 && multiple"
      class="sd-reference__list sd-reference__list--missing"
    >
      <div class="sd-reference__missing-title">引用已失效（取消勾选即可移除）</div>
      <label v-for="name in missing" :key="name" class="sd-reference__option">
        <input type="checkbox" checked @change="toggle(name)" />
        <span>{{ name }}</span>
      </label>
    </div>
    <div
      v-else-if="!loading && !error && missing.length > 0"
      class="sd-reference__hint sd-reference__hint--error"
    >
      引用已失效：{{ missing.join("、") }}
    </div>
  </div>
</template>

<style scoped>
.sd-reference {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sd-reference__hint {
  font-size: 11.5px;
  color: #9ca3af;
  padding: 5px 0;
}

.sd-reference__hint--error {
  color: rgb(var(--colors-danger, 215 29 29));
}

.sd-reference__list {
  max-height: 160px;
  overflow: auto;
  border: 1px solid #d8dce5;
  border-radius: 4px;
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.sd-reference__option {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 4px 6px;
  border-radius: 3px;
  font-size: 12.5px;
  color: #374151;
  cursor: pointer;
}

.sd-reference__option:hover {
  background: #f7f8fa;
}

.sd-reference__id {
  margin-left: auto;
  font-size: 10.5px;
  color: #9ca3af;
}

.sd-reference__list--missing {
  border-style: dashed;
  border-color: rgb(var(--colors-danger, 215 29 29) / 35%);
  background: rgb(var(--colors-danger, 215 29 29) / 4%);
}

.sd-reference__missing-title {
  padding: 2px 6px 4px;
  font-size: 11.5px;
  font-weight: 600;
  color: rgb(var(--colors-danger, 215 29 29));
}
</style>