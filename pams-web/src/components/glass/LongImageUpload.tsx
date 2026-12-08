import { useEffect, useRef } from 'react'
import { App, Upload } from 'antd'
import { PlusOutlined } from '@ant-design/icons'
import { downloadUrl } from '@/api/file'
import FileUploadProgress from '@/components/file/FileUploadProgress'
import { useRetriableUpload } from '@/hooks/useRetriableUpload'

/**
 * 长图上传：手动上传拿 FileRec，回填 /api/files/{id}/download；受控 Form.Item value/onChange。
 * - uid 用 url 保证跨渲染稳定（避免 antd 反复重挂载导致缩略图闪烁）
 * - valueRef 同步最新值，避免上传期间移除旧图时写回过期列表
 */
export default function LongImageUpload({
  value,
  onChange,
  onUploadingChange,
  max = 9,
}: {
  value?: string[]
  onChange?: (urls: string[]) => void
  onUploadingChange?: (uploading: boolean) => void
  max?: number
}) {
  const { message } = App.useApp()
  const valueRef = useRef(value)
  valueRef.current = value
  const { transfer, cancel, upload, retry } = useRetriableUpload({
    bizType: 'article',
    onUploaded: rec => {
      if ((valueRef.current?.length ?? 0) >= max) return
      const next = [...(valueRef.current ?? []), downloadUrl(rec.id)]
      valueRef.current = next
      onChange?.(next)
      message.success('长图已上传')
    },
    onFailure: () => message.error('长图上传未完成，请重试或重新选择图片'),
  })
  const uploading = !!transfer
  useEffect(() => {
    if (!uploading) return
    onUploadingChange?.(true)
    return () => onUploadingChange?.(false)
  }, [uploading, onUploadingChange])
  const list = (value ?? []).map((url, i) => ({
    uid: url,
    name: `长图${i + 1}`,
    status: 'done' as const,
    url,
  }))
  const hasRoom = list.length < max
  return (
    <>
      <Upload
        listType="picture-card"
        accept="image/*"
        fileList={list}
        disabled={uploading}
        beforeUpload={() => hasRoom || Upload.LIST_IGNORE}
        customRequest={({ file, onSuccess, onError }) => upload(file as File, onSuccess, onError)}
        onChange={({ file }) => {
          if (file.status !== 'removed') return
          const next = (valueRef.current ?? []).filter((u) => u !== file.url)
          valueRef.current = next
          onChange?.(next)
        }}
      >
        {hasRoom && (
          <div>
            <PlusOutlined />
            <div style={{ marginTop: 8 }}>上传长图</div>
          </div>
        )}
      </Upload>
      <FileUploadProgress label="正在上传长图" transfer={transfer} cancel={cancel}
        retry={hasRoom ? retry : undefined} />
    </>
  )
}
