<script setup>
import { computed } from 'vue'
import { statusMeta } from '../utils/format'

const props = defineProps({
  status: { type: String, required: true }
})

const meta = computed(() => statusMeta(props.status))
</script>

<template>
  <el-tag :type="meta.type" effect="light" round size="small">{{ meta.label }}</el-tag>
</template>