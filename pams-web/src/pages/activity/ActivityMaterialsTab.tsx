import { useCallback, useEffect, useRef, useState } from 'react'
import { App, Button, Form, Input, Select, Space, Upload } from 'antd'
import { FileTextOutlined, PlusOutlined } from '@ant-design/icons'
import { isAxiosError, isCancel } from 'axios'
import {
  listMaterials,
  createMaterial,
  MATERIAL_BIZ_TYPE_MAP,
  MATERIAL_BIZ_TYPE_OPTIONS,
  type MaterialVO,
} from '@/api/material'
import { uploadFile } from '@/api/file'
import { getAuthSessionVersion } from '@/stores/auth'
import { useFileTransfer } from '@/hooks/useFileTransfer'
import FileTransferProgress from '@/components/file/FileTransferProgress'
import FileDownloadButton from '@/components/file/FileDownloadButton'
import GlassCard from '@/components/glass/GlassCard'
import GlassTable from './ActivityTable'
import FilePreviewModal from '@/components/file/FilePreviewModal'
import FormSurface from '@/components/form/FormSurface'
import { useHasPerm } from '@/components/glass/RequireRole'
import { createRequestId } from '@/utils/requestId'

export default function ActivityMaterialsTab({
  activityId,
  readOnly, execution, required, openChecklist,
  onChanged,
}: {
  activityId: number
  readOnly?: boolean
  execution?: string
  required?: string
  openChecklist?: () => void
  onChanged: () => void
}) {
  const { message, modal } = App.useApp(),
    hasPerm = useHasPerm(),
    [form] = Form.useForm()
  const [rows, setRows] = useState<MaterialVO[]>([]),
    [total, setTotal] = useState(0),
    [page, setPage] = useState(1)
  const [keyword, setKeyword] = useState(''),
    [bizType, setBizType] = useState<string>(),
    [loading, setLoading] = useState(false),
    [failed, setFailed] = useState(false)
  const [preview, setPreview] = useState<MaterialVO | null>(null),
    [open, setOpen] = useState(false),
    [saving, setSaving] = useState(false),
    [file, setFile] = useState<File | null>(null)
  const upload = useFileTransfer()
  const uploadedFile = useRef<{ file: File; bizType: string; requestId: string; id?: number }>()
  const association = useRef<Parameters<typeof createMaterial>[0]>()
  const savingRef = useRef(false)
  const load = useCallback(async () => {
    setLoading(true)
    setFailed(false)
    try {
      const result = await listMaterials({
        activityId,
        keyword: keyword || undefined,
        bizType,
        page,
        size: 10,
      })
      setRows(result.records)
      setTotal(result.total)
    } catch {
      setFailed(true)
    } finally {
      setLoading(false)
    }
  }, [activityId, keyword, bizType, page])
  useEffect(() => {
    void load()
  }, [load])
  const close = () => {
    if (saving) return
    const discard = () => {
      const refresh = !!association.current
      setOpen(false)
      setFile(null)
      uploadedFile.current = undefined
      association.current = undefined
      form.resetFields()
      if (refresh) {
        void load()
        onChanged()
      }
    }
    if (file || form.isFieldsTouched())
      modal.confirm({
        title: '放弃未上传的材料？',
        content: association.current
          ? '本次关联可能已保存。关闭后可在活动材料列表中查看。'
          : '所选文件和材料说明尚未保存。',
        okText: '放弃修改',
        cancelText: '继续编辑',
        onOk: discard,
      })
    else discard()
  }
  const save = async () => {
    if (savingRef.current) return
    const session = getAuthSessionVersion()
    savingRef.current = true
    try {
      const values = await form.validateFields()
      if (session !== getAuthSessionVersion()) return
      if (!file) { message.warning('请选择文件'); return }
      setSaving(true)
      const previous = uploadedFile.current
      const uploaded: NonNullable<typeof uploadedFile.current> = previous?.file === file && previous.bizType === values.bizType
        ? previous : { file, bizType: values.bizType, requestId: createRequestId() }
      uploadedFile.current = uploaded
      if (uploaded.id == null) {
        const request = upload.start()
        if (!request) return
        try {
          const record = await uploadFile(file, values.bizType, {
            ...request.options, uploadRequestId: uploaded.requestId,
          })
          if (!request.isCurrent() || request.options.signal?.aborted || session !== getAuthSessionVersion()) return
          uploaded.id = record.id
        } catch (error) {
          if (request.isCurrent() && !isCancel(error)) message.error('上传未完成，请重试')
          return
        } finally { request.finish() }
      }
      association.current ??= {
        activityId,
        fileId: uploaded.id,
        createRequestId: createRequestId(),
        bizType: values.bizType,
        name: file.name,
        description: values.description,
      }
      try {
        await createMaterial(association.current)
      } catch (error) {
        const status = isAxiosError(error) ? error.response?.status : undefined
        if (status === 400 || status === 403 || status === 409) association.current = undefined
        return
      }
      if (session !== getAuthSessionVersion()) return
      setOpen(false)
      setFile(null)
      uploadedFile.current = undefined
      association.current = undefined
      form.resetFields()
      await load()
      onChanged()
      message.success('材料已上传并关联当前活动')
    } catch {
      /* Keep the selected file and metadata so the upload can be retried. */
    } finally {
      savingRef.current = false
      setSaving(false)
    }
  }
  return (
    <GlassCard className="activity-materials-pane">
      <header className="activity-panel-head">
        <div>
          <h2>活动材料</h2>
          <p>集中查看当前活动关联的文件</p>
          {execution && <p>{execution}</p>}
          {required && <p>{required} {openChecklist && <Button type="link" onClick={openChecklist}>查看收尾清单</Button>}</p>}
        </div>
        {!readOnly && hasPerm('material:upload') && (
          <Button
            type="primary"
            icon={<PlusOutlined />}
            onClick={() => setOpen(true)}
          >
            上传材料
          </Button>
        )}
      </header>
      <div className="activity-pane-toolbar">
        <Input.Search
          allowClear
          aria-label="搜索材料名称"
          placeholder="搜索材料名称"
          onSearch={(value) => {
            setKeyword(value)
            setPage(1)
          }}
        />
        <Select
          allowClear
          aria-label="材料类型"
          placeholder="全部材料"
          options={MATERIAL_BIZ_TYPE_OPTIONS}
          value={bizType}
          onChange={(value) => {
            setBizType(value)
            setPage(1)
          }}
        />
        <span>共 {total} 份</span>
      </div>
      {failed && (
        <p role="alert" className="activity-inline-note error">
          材料加载失败。
          <Button type="link" onClick={load}>
            重新加载
          </Button>
        </p>
      )}
      <GlassTable<MaterialVO>
        rowKey="id"
        loading={loading}
        dataSource={rows}
        scroll={{ x: 700 }}
        columns={[
          {
            title: '文件名称',
            dataIndex: 'name',
            render: (name: string, record) => (
              <Space>
                <FileTextOutlined />
                <div>
                  <Button
                    type="link"
                    disabled={!record.fileId}
                    onClick={() => setPreview(record)}
                  >
                    {name}
                  </Button>
                  <small className="business-table-meta">
                    {record.originFilename ||
                      MATERIAL_BIZ_TYPE_MAP[record.bizType]}
                  </small>
                </div>
              </Space>
            ),
          },
          {
            title: '材料类型',
            dataIndex: 'bizType',
            render: (value: string) => MATERIAL_BIZ_TYPE_MAP[value] || value,
          },
          {
            title: '上传时间',
            dataIndex: 'createdAt',
            render: (value: string) =>
              value?.replace('T', ' ').slice(0, 16) || '—',
          },
          {
            title: '操作',
            render: (_, r) => (
              <Space>
                <Button
                  type="link"
                  disabled={!r.fileId}
                  onClick={() => setPreview(r)}
                >
                  预览
                </Button>
                <FileDownloadButton
                  type="link"
                  fileId={r.fileId}
                  fileName={r.originFilename || r.name}
                />
              </Space>
            ),
          },
        ]}
        pagination={{ current: page, pageSize: 10, total, onChange: setPage }}
      />
      {preview?.fileId && (
        <FilePreviewModal
          open
          onClose={() => setPreview(null)}
          fileId={preview.fileId}
          fileName={preview.originFilename || preview.name}
        />
      )}
      <FormSurface
        mode="drawer"
        title="上传活动材料"
        description="上传后自动关联当前活动。"
        open={open}
        onCancel={close}
        footer={
          <Space>
            <Button onClick={close} disabled={saving}>
              取消
            </Button>
            <Button type="primary" loading={saving} onClick={save}>
              {association.current ? '重试关联' : '上传并关联'}
            </Button>
          </Space>
        }
      >
        {upload.transfer && <Space size="small" wrap>
          <FileTransferProgress label="正在上传材料" percent={upload.transfer.percent} />
          <Button type="link" onClick={upload.cancel}>取消上传</Button>
        </Space>}
        {saving && !upload.transfer && <p role="status">正在关联活动材料</p>}
        {!saving && association.current && <p role="status">未收到关联确认，请重试当前提交。</p>}
        <Form
          form={form}
          layout="vertical"
          disabled={saving || !!association.current}
          initialValues={{ bizType: 'OTHER' }}
        >
          <Form.Item label="文件" required>
            <Upload
              disabled={saving || !!association.current}
              beforeUpload={() => false}
              onChange={(info) =>
                setFile(info.fileList.at(-1)?.originFileObj ?? null)
              }
              fileList={
                file
                  ? [{ uid: 'selected', name: file.name, status: 'done' }]
                  : []
              }
              onRemove={() => {
                setFile(null)
                return true
              }}
              maxCount={1}
            >
              <Button>选择文件</Button>
            </Upload>
          </Form.Item>
          <Form.Item
            name="bizType"
            label="材料类型"
            rules={[{ required: true }]}
          >
            <Select options={MATERIAL_BIZ_TYPE_OPTIONS} />
          </Form.Item>
          <Form.Item name="description" label="材料说明">
            <Input.TextArea rows={4} maxLength={1000} />
          </Form.Item>
        </Form>
      </FormSurface>
    </GlassCard>
  )
}
