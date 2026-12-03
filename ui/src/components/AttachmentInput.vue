<script lang="ts" setup>
import { computed, ref, resolveComponent } from "vue";
import { VButton } from "@halo-dev/components";
import { utils } from "@halo-dev/ui-shared";
import type { AttachmentLike } from "@halo-dev/ui-shared";
import RiImageLine from "~icons/ri/image-line";
import RiVideoLine from "~icons/ri/video-line";
import RiFolderOpenLine from "~icons/ri/folder-open-line";

const props = withDefaults(
  defineProps<{
    modelValue?: string;
    accept?: "image" | "video";
  }>(),
  { modelValue: "", accept: "image" }
);

const emit = defineEmits<{ "update:modelValue": [value: string] }>();

// Halo registers this host component globally; resolve it inside setup().
const AttachmentSelectorModal = resolveComponent("AttachmentSelectorModal");
const visible = ref(false);

const value = computed({
  get: () => props.modelValue ?? "",
  set: (next: string) => emit("update:modelValue", next),
});

const isVideo = computed(() => props.accept === "video");

function pick() {
  visible.value = true;
}

function onSelect(attachments: AttachmentLike[]) {
  visible.value = false;
  const first = attachments[0];
  if (!first) {
    return;
  }
  const simple = utils.attachment.convertToSimple(first);
  const url = simple?.url ?? utils.attachment.getUrl(first);
  if (url) {
    value.value = url;
  }
}
</script>

<template>
  <div class="sd-attach">
    <div v-if="value" class="sd-attach__preview">
      <img v-if="!isVideo" class="sd-attach__thumb" :src="value" alt="" />
      <span v-else class="sd-attach__video">
        <RiVideoLine class="sd-attach__video-icon" />
      </span>
      <span class="sd-attach__name sd-mono">{{ value }}</span>
      <VButton size="sm" @click="value = ''">清除</VButton>
    </div>

    <div class="sd-attach__row">
      <span class="sd-attach__icon">
        <RiImageLine v-if="!isVideo" />
        <RiVideoLine v-else />
      </span>
      <input
        v-model="value"
        class="sd-input"
        :placeholder="isVideo ? '/upload/xxx.mp4 或外链' : '/upload/xxx.webp 或外链'"
      />
      <VButton size="sm" @click="pick">
        <template #icon><RiFolderOpenLine /></template>
        选择附件
      </VButton>
    </div>

    <component
      :is="AttachmentSelectorModal"
      v-if="visible"
      :accepts="isVideo ? ['video/*'] : ['image/*']"
      :max="1"
      @select="onSelect"
      @close="visible = false"
    />
  </div>
</template>

<style scoped>
.sd-attach {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.sd-attach__row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

/* The URL field must shrink first; otherwise the row overlaps the next grid
   column inside the two-column record form. */
.sd-attach__row .sd-input {
  flex: 1 1 0;
  width: auto;
  min-width: 0;
}

.sd-attach__icon {
  width: 28px;
  height: 28px;
  border-radius: 5px;
  display: grid;
  place-items: center;
  color: #6b7280;
  background: #f4f5f7;
  flex: 0 0 auto;
}

.sd-attach__icon svg {
  width: 15px;
  height: 15px;
}

.sd-attach__preview {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border: 1px solid #eaecf0;
  border-radius: 4px;
  background: #fbfcfd;
}

.sd-attach__thumb {
  width: 42px;
  height: 28px;
  object-fit: cover;
  border-radius: 4px;
  flex: 0 0 auto;
}

.sd-attach__video {
  width: 42px;
  height: 28px;
  border-radius: 4px;
  background: #eef1f8;
  color: #3b4a75;
  display: grid;
  place-items: center;
  flex: 0 0 auto;
}

.sd-attach__video-icon {
  width: 15px;
  height: 15px;
}

.sd-attach__name {
  flex: 1;
  min-width: 0;
  font-size: 11.5px;
  color: #6b7280;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>