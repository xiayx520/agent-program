<script setup lang="ts">
import ChatRoom from '@/components/ChatRoom.vue'

const buildUrl = (message: string, streamId: string) => {
  return `/api/ai/chat/manus?message=${encodeURIComponent(message)}&streamId=${encodeURIComponent(streamId)}`
}
</script>

<template>
  <ChatRoom
    title="AI 超级智能体"
    :build-url="buildUrl"
    :chunk-separator="'  \n'"
    :timeout="300000"
  />
</template>
