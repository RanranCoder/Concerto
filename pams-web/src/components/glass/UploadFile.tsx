import { useState } from 'react'
import { App, Button, Space, Upload } from 'antd'
import { InboxOutlined } from '@ant-design/icons'
import { isCancel } from 'axios'
import { uploadFile } from '@/api/file'
import { useFileTransfer } from '@/hooks/useFileTransfer'
import FileTransferProgress from '@/components/file/FileTransferProgress'

interface UploadFileProps {
  bizType?: string
  onUploadStart?: () => void
  /** 上传成功回调（返回新文件 fileId） */
  onUploaded: (fileId: number) => void
}

/** 拖拽上传组件：antd Upload.Dragger + 进度，成功后回调 fileId */
export default function UploadFile({ bizType, onUploadStart, onUploaded }: UploadFileProps) {
  const { message } = App.useApp()
  const { transfer, start, cancel } = useFileTransfer()
  const [retryFile, setRetryFile] = useState<File>()
  const upload = (file: File, onSuccess?: (data: unknown) => void, onError?: (error: Error) => void) => {
    const request = start()
    if (!request) return
    onUploadStart?.()
    setRetryFile(undefined)
    void uploadFile(file, bizType, request.options).then(rec => {
      if (!request.isCurrent() || request.options.signal?.aborted) return
      onUploaded(rec.id)
      message.success(`文件 ${rec.filename} 上传成功`)
      onSuccess?.(rec)
    }, error => {
      if (!request.isCurrent()) return
      onError?.(error)
      if (isCancel(error)) return
      setRetryFile(file)
      message.error('上传未完成，请重试')
    }).finally(request.finish)
    return { abort: request.abort }
  }

  return (
    <div>
      <Upload.Dragger
        maxCount={1}
        showUploadList={false}
        disabled={!!transfer}
        customRequest={({ file, onSuccess, onError }) => upload(file as File, onSuccess, onError)}
      >
        <p className="ant-upload-drag-icon"><InboxOutlined /></p>
        <p className="ant-upload-text">{transfer ? '正在上传文件' : '点击或拖拽文件到此处上传'}</p>
      </Upload.Dragger>
      {transfer && <Space size="small" wrap>
        <FileTransferProgress label="正在上传" percent={transfer.percent} />
        {transfer.percent === 100 && <span role="status">等待服务器确认</span>}
        <Button type="link" onClick={cancel}>取消上传</Button>
      </Space>}
      {retryFile && <Button type="link" onClick={() => upload(retryFile)}>重试上传</Button>}
    </div>
  )
}
