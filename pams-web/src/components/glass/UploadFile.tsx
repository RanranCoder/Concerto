import { App, Upload } from 'antd'
import { InboxOutlined } from '@ant-design/icons'
import { useRetriableUpload } from '@/hooks/useRetriableUpload'
import FileUploadProgress from '@/components/file/FileUploadProgress'

interface UploadFileProps {
  bizType?: string
  onUploadStart?: () => void
  /** 上传成功回调（返回新文件 fileId） */
  onUploaded: (fileId: number) => void
}

/** 拖拽上传组件：antd Upload.Dragger + 进度，成功后回调 fileId */
export default function UploadFile({ bizType, onUploadStart, onUploaded }: UploadFileProps) {
  const { message } = App.useApp()
  const { transfer, cancel, upload, retry } = useRetriableUpload({
    bizType,
    onUploadStart,
    onUploaded: rec => {
      onUploaded(rec.id)
      message.success(`文件 ${rec.filename} 上传成功`)
    },
    onFailure: () => message.error('上传未完成，请重试或重新选择文件'),
  })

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
      <FileUploadProgress label="正在上传" transfer={transfer} cancel={cancel} retry={retry} />
    </div>
  )
}
