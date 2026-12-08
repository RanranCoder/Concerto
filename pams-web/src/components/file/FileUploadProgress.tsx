import { Button, Space } from 'antd'
import FileTransferProgress from './FileTransferProgress'

export default function FileUploadProgress({ label, transfer, cancel, retry }: {
  label: string
  transfer?: { percent: number | null }
  cancel: () => void
  retry?: () => void
}) {
  if (!transfer) return retry ? <Button type="link" onClick={retry}>重试上传</Button> : null
  return (
    <Space size="small" wrap>
      <FileTransferProgress label={label} percent={transfer.percent} />
      {transfer.percent === 100 && <span role="status">等待服务器确认</span>}
      <Button type="link" onClick={cancel}>取消上传</Button>
    </Space>
  )
}
