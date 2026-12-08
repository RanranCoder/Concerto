import { App, Button, Space, type ButtonProps } from 'antd'
import { isCancel } from 'axios'
import { downloadFile } from '@/api/file'
import { useFileTransfer } from '@/hooks/useFileTransfer'
import FileTransferProgress from './FileTransferProgress'

export default function FileDownloadButton({ fileId, fileName, children = '下载', disabled, ...button }: {
  fileId?: number | null
  fileName: string
} & Pick<ButtonProps, 'type' | 'size' | 'icon' | 'children' | 'disabled' | 'aria-label'>) {
  const { message } = App.useApp()
  const { transfer, start, cancel } = useFileTransfer()
  const download = async () => {
    if (!fileId) return
    const request = start()
    if (!request) return
    try {
      await downloadFile(fileId, fileName, request.options)
    } catch (error) {
      if (request.isCurrent() && !isCancel(error)) message.error('下载失败，请重试')
    } finally {
      request.finish()
    }
  }
  return (
    <Space size="small" wrap>
      <Button
        {...button}
        aria-label={transfer ? '取消下载' : button['aria-label']}
        disabled={disabled || !fileId}
        onClick={transfer ? cancel : download}
      >
        {transfer ? '取消下载' : children}
      </Button>
      {transfer && <FileTransferProgress label="正在下载" percent={transfer.percent} />}
    </Space>
  )
}
