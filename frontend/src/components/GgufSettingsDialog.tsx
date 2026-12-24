import { useState } from 'react'
import { HugeiconsIcon } from '@hugeicons/react'
import { Copy01Icon, Link01Icon, SlidersHorizontalIcon } from '@hugeicons/core-free-icons'
import { GlassButton, GlassTabs } from '@/components/liquid-glass'
import {
  GlassDialog,
  GlassDialogClose,
  GlassDialogContent,
  GlassDialogDescription,
  GlassDialogFooter,
  GlassDialogIcon,
  GlassDialogTitle,
} from '@/components/liquid-glass/glass-dialog'
import { GlassInput } from '@/components/liquid-glass/glass-input'
import { toast } from '@/components/liquid-glass/glass-toast'
import { tr } from '@/i18n'
import type { ModelCatalogInfo, UiLang } from '@/types'

interface GgufSettingsDialogProps {
  open: boolean
  onOpenChange: (open: boolean) => void
  uiLang: UiLang
  engine: 'transformers' | 'gguf'
  ggufUrl: string
  remoteApiUrl: string
  selectedModel: ModelCatalogInfo | undefined
  onSave: (next: {
    engine: 'transformers' | 'gguf'
    ggufUrl: string
    remoteApiUrl: string
  }) => void
}

export function GgufSettingsDialog({
  open,
  onOpenChange,
  uiLang,
  engine,
  ggufUrl,
  remoteApiUrl,
  selectedModel,
  onSave,
}: GgufSettingsDialogProps) {
  const [draftEngine, setDraftEngine] = useState<'transformers' | 'gguf'>(engine)
  const [draftGgufUrl, setDraftGgufUrl] = useState(ggufUrl)
  const [draftRemoteApi, setDraftRemoteApi] = useState(remoteApiUrl)

  const handleOpenChange = (nextOpen: boolean) => {
    if (nextOpen) {
      setDraftEngine(engine)
      setDraftGgufUrl(ggufUrl)
      setDraftRemoteApi(remoteApiUrl)
    }
    onOpenChange(nextOpen)
  }

  const ggufCmd =
    selectedModel?.gguf_llama_cmd ||
    'llama serve -hf ggml-org/cohere-transcribe-2.0-nano-GGUF --port 8080'

  const copyCommand = async () => {
    try {
      await navigator.clipboard.writeText(ggufCmd)
      toast.success(tr(uiLang, 'copied'))
    } catch {
      toast.error(tr(uiLang, 'failed'))
    }
  }

  const handleSave = () => {
    onSave({
      engine: draftEngine,
      ggufUrl: draftGgufUrl.trim() || 'http://127.0.0.1:8080',
      remoteApiUrl: draftRemoteApi.trim().replace(/\/+$/, ''),
    })
    onOpenChange(false)
  }

  return (
    <GlassDialog open={open} onOpenChange={handleOpenChange}>
      <GlassDialogContent>
        <GlassDialogIcon>
          <HugeiconsIcon icon={SlidersHorizontalIcon} />
        </GlassDialogIcon>
        <GlassDialogTitle>{tr(uiLang, 'ggufDialogTitle')}</GlassDialogTitle>
        <GlassDialogDescription>{tr(uiLang, 'ggufDialogDesc')}</GlassDialogDescription>

        <div className="flex min-h-0 max-h-[55vh] flex-col gap-4 overflow-x-hidden overflow-y-auto px-0.5 py-1">
          <div className="flex min-w-0 flex-col gap-2">
            <span className="text-xs font-semibold opacity-75">
              {tr(uiLang, 'engineLabel')}
            </span>
            <div className="w-fit max-w-full">
              <GlassTabs
                aria-label={tr(uiLang, 'engineLabel')}
                size="md"
                value={draftEngine}
                onValueChange={(v) => setDraftEngine(v === 'gguf' ? 'gguf' : 'transformers')}
                options={[
                  { value: 'transformers', label: 'Transformers' },
                  { value: 'gguf', label: 'GGUF (llama.cpp)' },
                ]}
              />
            </div>
            <p className="text-xs leading-relaxed opacity-70">
              {draftEngine === 'transformers'
                ? tr(uiLang, 'engineTf')
                : tr(uiLang, 'engineGguf')}
            </p>
          </div>

          {draftEngine === 'gguf' && (
            <div className="flex min-w-0 flex-col gap-1.5">
              <label className="text-xs font-semibold opacity-75">
                {tr(uiLang, 'ggufUrlLabel')}
              </label>
              <GlassInput
                size="md"
                value={draftGgufUrl}
                onValueChange={setDraftGgufUrl}
                clearLabel={tr(uiLang, 'clearSearch')}
                placeholder="http://127.0.0.1:8080"
                className="w-full"
                inputClassName="sawt-mono text-xs"
              />
            </div>
          )}

          <div className="flex min-w-0 flex-col gap-1.5">
            <label className="text-xs font-semibold opacity-75">
              {tr(uiLang, 'remoteApiLabel')}
            </label>
            <GlassInput
              size="md"
              start={<HugeiconsIcon icon={Link01Icon} />}
              value={draftRemoteApi}
              onValueChange={setDraftRemoteApi}
              clearLabel={tr(uiLang, 'clearSearch')}
              placeholder="http://127.0.0.1:7860"
              className="w-full"
              inputClassName="sawt-mono text-xs"
            />
            <p className="text-xs leading-relaxed opacity-65">
              {tr(uiLang, 'remoteApiHint')}
            </p>
          </div>

          <div className="flex min-w-0 flex-col gap-2 rounded-2xl border border-current/10 bg-current/[0.04] p-3">
            <div className="flex items-center justify-between gap-2">
              <span className="text-xs font-semibold opacity-80">
                {tr(uiLang, 'ggufCmdTitle')}
              </span>
              <GlassButton
                size="sm"
                icon={<HugeiconsIcon icon={Copy01Icon} />}
                onClick={copyCommand}
              >
                {tr(uiLang, 'copyBtn')}
              </GlassButton>
            </div>
            <code
              dir="ltr"
              className="sawt-mono block overflow-x-auto rounded-xl bg-black/8 px-3 py-2 text-left text-[11.5px] leading-relaxed dark:bg-white/8"
            >
              {ggufCmd}
            </code>
            {selectedModel && (
              <p className="text-[11.5px] leading-relaxed opacity-70">
                <span dir="ltr" className="sawt-mono">
                  Q4_K_M ~{selectedModel.gguf_q4_mb} MB · Q8_0 ~{selectedModel.gguf_q8_mb} MB
                </span>
                <br />
                <a
                  href={`https://huggingface.co/${selectedModel.hf_repo}`}
                  target="_blank"
                  rel="noreferrer"
                  dir="ltr"
                  className="sawt-mono break-all underline decoration-current/40 underline-offset-2 hover:opacity-100"
                >
                  {selectedModel.hf_repo}
                </a>
              </p>
            )}
          </div>
        </div>

        <GlassDialogFooter>
          <GlassDialogClose>{tr(uiLang, 'closeBtn')}</GlassDialogClose>
          <GlassDialogClose variant="solid" onClick={handleSave}>
            {tr(uiLang, 'saveBtn')}
          </GlassDialogClose>
        </GlassDialogFooter>
      </GlassDialogContent>
    </GlassDialog>
  )
}
