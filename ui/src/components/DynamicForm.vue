<script lang="ts" setup>
import { reactive, ref, watch } from "vue";
import { Toast, VButton, VSwitch } from "@halo-dev/components";
import {
  newRecord,
  type FieldDef,
  type ShowRecord,
  type ShowType,
} from "@/api";
import AttachmentInput from "./AttachmentInput.vue";
import ListInput from "./ListInput.vue";
import ReferenceSelect from "./ReferenceSelect.vue";

const props = defineProps<{
  type: ShowType;
  record?: ShowRecord | null;
}>();

const emit = defineEmits<{ save: [record: ShowRecord] }>();

const form = reactive<Record<string, string>>({});
const extras = ref<Array<{ key: string; value: string }>>([]);
const weight = ref(100);
const enabled = ref(true);
/**
 * Keys that are no longer part of the type definition but still exist on this
 * record. They are not rendered, but must be preserved on save; otherwise a
 * single edit would permanently delete values of deleted fields.
 */
const legacyData = ref<Record<string, string>>({});

function init() {
  Object.keys(form).forEach((key) => delete form[key]);
  const currentKeys = new Set(
    (props.type.spec.fields ?? []).map((field) => field.key)
  );
  const legacy: Record<string, string> = {};
  if (props.record?.spec.data) {
    for (const [key, value] of Object.entries(props.record.spec.data)) {
      if (!currentKeys.has(key)) {
        legacy[key] = value;
      }
    }
  }
  legacyData.value = legacy;

  for (const field of props.type.spec.fields ?? []) {
    form[field.key] =
      props.record?.spec.data?.[field.key] ??
      (props.record ? "" : field.defaultValue ?? "");
  }
  weight.value = props.record?.spec.weight ?? 100;
  enabled.value = props.record?.spec.enabled !== false;
  extras.value = Object.entries(props.record?.spec.extras ?? {}).map(
    ([key, value]) => ({ key, value })
  );
}

watch([() => props.type, () => props.record], init, { immediate: true });

function optionsFor(field: FieldDef): string[] {
  const options = [...(field.options ?? [])];
  const current = form[field.key];
  if (current && !options.includes(current)) {
    options.push(current);
  }
  return options;
}

function setBoolean(key: string, value: boolean) {
  form[key] = value ? "true" : "false";
}

function onBoolean(field: FieldDef, value: boolean) {
  setBoolean(field.key, value);
}

function normalizeColor(value: string): string {
  return /^#[0-9a-f]{6}$/i.test(value) ? value : "#000000";
}

function onColor(field: FieldDef, event: Event) {
  form[field.key] = (event.target as HTMLInputElement).value;
}

function addExtra() {
  extras.value.push({ key: "", value: "" });
}

function removeExtra(index: number) {
  extras.value.splice(index, 1);
}

function isListField(field: FieldDef): boolean {
  return field.type === "list" || field.type === "list_image";
}

function listItemType(field: FieldDef): string {
  if (field.type === "list_image") {
    return "image";
  }
  return field.itemType || "text";
}

function fullWidth(field: FieldDef): boolean {
  return ["textarea", "reference"].includes(field.type) || isListField(field);
}

function submit() {
  const data: Record<string, string> = {};
  for (const field of props.type.spec.fields ?? []) {
    const value = form[field.key] ?? "";
    // On create the server fills a missing key with defaultValue. Send an
    // explicit empty string when the admin cleared a prefilled default, so the
    // missing key is not mistaken for "use the default".
    if (value !== "" || (!props.record && field.defaultValue != null)) {
      data[field.key] = value;
    }
  }

  const extrasMap: Record<string, string> = {};
  const seen = new Set<string>();
  for (const row of extras.value) {
    const key = row.key.trim();
    if (!key) {
      continue;
    }
    if (key.startsWith("_")) {
      Toast.warning("extras 的 key 不能以 _ 开头");
      return;
    }
    // A key left behind by a deleted field is merged back into data on save, so
    // it collides on the server too. Reject it here instead of failing the write.
    if (
      Object.prototype.hasOwnProperty.call(data, key) ||
      Object.prototype.hasOwnProperty.call(legacyData.value, key)
    ) {
      Toast.warning(`extras 与字段或已删除字段重名：${key}`);
      return;
    }
    if (seen.has(key)) {
      Toast.warning(`extras key 重复：${key}`);
      return;
    }
    seen.add(key);
    if (row.value !== "") {
      extrasMap[key] = row.value;
    }
  }

  const next: ShowRecord = props.record
    ? (JSON.parse(JSON.stringify(props.record)) as ShowRecord)
    : newRecord(props.type.spec.slug);
  next.spec.typeSlug = props.type.spec.slug;
  // Keep values of fields that were deleted from the type definition.
  next.spec.data = { ...legacyData.value, ...data };
  next.spec.extras = extrasMap;
  // 0 is a valid weight; only an empty/invalid input falls back to 100.
  // The schema stores an integer, so trim fractional input before submitting.
  const rawWeight = String(weight.value ?? "").trim();
  const parsedWeight = Math.trunc(Number(rawWeight));
  next.spec.weight =
    rawWeight !== "" && Number.isFinite(parsedWeight) ? parsedWeight : 100;
  next.spec.enabled = enabled.value;
  emit("save", next);
}

defineExpose({ submit });
</script>

<template>
  <div class="sd-form-grid">
    <div
      v-for="field in type.spec.fields"
      :key="field.key"
      class="sd-form-item"
      :class="{ 'span-2': fullWidth(field) }"
    >
      <label :for="`sd-field-${field.key}`">{{ field.label }}</label>

      <textarea
        v-if="field.type === 'textarea'"
        :id="`sd-field-${field.key}`"
        v-model="form[field.key]"
        class="sd-textarea"
        :placeholder="field.placeholder"
      />

      <select
        v-else-if="field.type === 'select'"
        :id="`sd-field-${field.key}`"
        v-model="form[field.key]"
        class="sd-select"
      >
        <option value="">未选择</option>
        <option v-for="option in optionsFor(field)" :key="option" :value="option">
          {{ option }}
        </option>
      </select>

      <div v-else-if="field.type === 'boolean'" class="sd-switch-row">
        <VSwitch
          :model-value="form[field.key] === 'true'"
          @update:model-value="onBoolean(field, $event)"
        />
        <span>{{ form[field.key] === "true" ? "是" : "否" }}</span>
      </div>

      <AttachmentInput
        v-else-if="field.type === 'image' || field.type === 'video'"
        v-model="form[field.key]"
        :accept="field.type === 'video' ? 'video' : 'image'"
      />

      <ListInput
        v-else-if="isListField(field)"
        v-model="form[field.key]"
        :separator="field.listSeparator || '|'"
        :max-items="field.maxItems || 20"
        :item-type="listItemType(field)"
        :options="field.options || []"
      />

      <ReferenceSelect
        v-else-if="field.type === 'reference'"
        v-model="form[field.key]"
        :field="field"
      />

      <div v-else-if="field.type === 'color'" class="sd-color-row">
        <input
          class="sd-color-swatch"
          type="color"
          :value="normalizeColor(form[field.key] ?? '')"
          @input="onColor(field, $event)"
        />
        <input
          :id="`sd-field-${field.key}`"
          v-model="form[field.key]"
          class="sd-input sd-mono"
          placeholder="#1f2937"
        />
      </div>

      <input
        v-else
        :id="`sd-field-${field.key}`"
        v-model="form[field.key]"
        class="sd-input"
        :type="field.type === 'number' ? 'number' : field.type === 'date' ? 'date' : 'text'"
        :step="field.type === 'number' ? 'any' : undefined"
        :placeholder="field.placeholder"
      />

      <div v-if="field.help" class="sd-help">{{ field.help }}</div>
    </div>

    <div class="sd-form-divider">附加字段（extras）</div>
    <div class="span-2">
      <div v-for="(row, index) in extras" :key="index" class="sd-extra-row">
        <input v-model="row.key" class="sd-input sd-mono" placeholder="key" />
        <input v-model="row.value" class="sd-input" placeholder="value" />
        <VButton size="sm" @click="removeExtra(index)">删除</VButton>
      </div>
      <VButton size="sm" @click="addExtra">+ 添加附加字段</VButton>
      <div class="sd-help">
        默认不输出；只有接口白名单写了 <span class="sd-mono">extras.&lt;key&gt;</span> 才会返回。
      </div>
    </div>

    <div class="sd-system-card">
      <div class="sd-system-card__label">权重</div>
      <div class="sd-system-card__body">
        <input
          v-model.number="weight"
          class="sd-input sd-mono"
          style="width: 80px; height: 30px"
          type="number"
          step="1"
        />
        <span class="sd-system-row__muted">数字小的在前，默认 100</span>
      </div>
    </div>

    <div class="sd-system-card">
      <div class="sd-system-card__label">启用</div>
      <div class="sd-system-card__body">
        <VSwitch v-model="enabled" />
        <span class="sd-system-row__muted">
          {{ enabled ? "公开接口会返回" : "公开接口不返回" }}
        </span>
      </div>
    </div>
  </div>
</template>

<style scoped>
.sd-extra-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr) auto;
  gap: 8px;
  margin-bottom: 8px;
}

.sd-color-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.sd-color-row .sd-input {
  flex: 1 1 0;
  width: auto;
  min-width: 0;
}

.sd-color-swatch {
  width: 34px;
  height: 34px;
  padding: 2px;
  border: 1px solid #d8dce5;
  border-radius: 4px;
  background: #fff;
  flex: 0 0 auto;
  cursor: pointer;
}
</style>