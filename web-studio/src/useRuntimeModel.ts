import { useState } from 'react'
import { useQuery } from '@tanstack/react-query'
import { api, useList, type AgentConnector, type ModelConnector } from './api'

export function useRuntimeModel(agent?: AgentConnector) {
  const models = useList<ModelConnector>('connectors/models')
  const binding = useQuery({
    queryKey: ['conversations/babata'],
    queryFn: () => api<{ modelConnectorId?: string }>('conversations/babata'),
  })
  const [choice, setChoice] = useState<{ key: string; value: string }>()
  const local = agent?.implementation === 'local-acp'
  const key = local ? 'acp-model-' + agent.id : 'platform'
  const options = local
    ? (agent.acpModels ?? []).map(value => ({ value, label: value }))
    : (models.data ?? []).filter(m => m.available).map(m => ({ value: m.id, label: m.name + ' · ' + m.modelKey }))
  const current = local ? sessionStorage.getItem(key) : binding.data?.modelConnectorId
  const preferred = choice?.key === key ? choice.value : current
  const value = options.find(o => o.value === preferred)?.value ?? options[0]?.value
  return {
    models, binding, options, value, missing: !local && !value,
    request: local ? { acpModelId: value } : { modelConnectorId: value },
    choose(value: string) { setChoice({ key, value }) },
    async remember(value: string) {
      if (local) {
        sessionStorage.setItem(key, value)
        setChoice({ key, value })
      } else {
        await api('conversations/model/' + value, { body: {} })
        await binding.refetch()
      }
    },
  }
}
