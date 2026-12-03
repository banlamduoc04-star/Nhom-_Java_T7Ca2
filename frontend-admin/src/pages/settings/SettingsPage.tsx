import { useCallback, useEffect, useState } from 'react'
import { Alert, Button, Card, Form, InputNumber, Popconfirm, Space, Table, Tag, Typography, message } from 'antd'
import { ApiOutlined, DeleteOutlined, SettingOutlined } from '@ant-design/icons'
import { branchApi, settingsApi } from '../../api/services'
import { errorText } from '../../api/client'
import type { Branch, ChannelKeyView, IssuedChannelKey, WebhookChannel } from '../../api/types'

const CHANNEL_LABEL: Record<WebhookChannel, string> = { SHOPEE: 'Shopee', TIKTOK: 'TikTok Shop' }

export default function SettingsPage() {
  const [loading, setLoading] = useState(false)
  const [saving, setSaving] = useState(false)
  const [form] = Form.useForm<{ reservationMinutes: number }>()

  const [keys, setKeys] = useState<ChannelKeyView[]>([])
  const [branches, setBranches] = useState<Branch[]>([])
  const [keysLoading, setKeysLoading] = useState(false)
  const [issuing, setIssuing] = useState<WebhookChannel | null>(null)
  const [revoking, setRevoking] = useState<WebhookChannel | null>(null)
  const [issued, setIssued] = useState<IssuedChannelKey | null>(null)

  const loadSettings = useCallback(async () => {
    setLoading(true)
    try {
      const data = await settingsApi.get()
      form.setFieldsValue({ reservationMinutes: data.reservationMinutes })
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setLoading(false)
    }
  }, [form])

  const loadKeys = useCallback(async () => {
    setKeysLoading(true)
    try {
      const [keyList, branchList] = await Promise.all([
        settingsApi.channelKeys(),
        branchApi.list().catch(() => [] as Branch[]),
      ])
      setKeys(keyList)
      setBranches(branchList)
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setKeysLoading(false)
    }
  }, [])

  useEffect(() => {
    loadSettings()
    loadKeys()
  }, [loadSettings, loadKeys])

  const handleSave = async (values: { reservationMinutes: number }) => {
    setSaving(true)
    try {
      await settingsApi.update({ reservationMinutes: values.reservationMinutes })
      message.success('Đã lưu cấu hình thành công')
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setSaving(false)
    }
  }

  const handleIssue = async (channel: WebhookChannel) => {
    setIssuing(channel)
    try {
      setIssued(await settingsApi.issueChannelKey(channel))
      await loadKeys()
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setIssuing(null)
    }
  }

  const handleRevoke = async (channel: WebhookChannel) => {
    setRevoking(channel)
    try {
      await settingsApi.revokeChannelKey(channel)
      if (issued?.channel === channel) {
        setIssued(null)
      }
      message.success(`Đã thu hồi API key của ${CHANNEL_LABEL[channel]}`)
      await loadKeys()
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setRevoking(null)
    }
  }

  const supportsDefaultBranch = keys.some((k) => k.defaultBranchId !== undefined)
  const branchName = (id?: string | null) => branches.find((b) => b.id === id)?.name ?? '—'

  return (
    <div style={{ maxWidth: 760 }}>
      <Typography.Title level={2}>Cài đặt hệ thống cửa hàng</Typography.Title>

      <Card title={<Space><SettingOutlined /><span>Cấu hình giữ hàng & tồn kho</span></Space>} loading={loading}>
        <Form form={form} layout="vertical" onFinish={handleSave}>
          <Form.Item
            name="reservationMinutes"
            label="Thời gian giữ hàng tự động cho đơn hàng online / Webhook (Phút)"
            extra="Sau thời gian này, nếu đơn hàng ở trạng thái Giữ hàng (Reserved) mà chưa được duyệt (Confirmed), tác vụ nền sẽ tự động hủy đơn và hoàn trả hàng khả dụng (Available) cho kho."
            rules={[
              { required: true, message: 'Vui lòng nhập số phút' },
              { type: 'number', min: 1, max: 1440, message: 'Thời gian từ 1 đến 1440 phút (24 giờ)' },
            ]}
          >
            <InputNumber style={{ width: '100%' }} min={1} max={1440} placeholder="30" addonAfter="phút" />
          </Form.Item>

          <Button type="primary" htmlType="submit" loading={saving}>
            Lưu cài đặt
          </Button>
        </Form>
      </Card>

      <Card
        style={{ marginTop: 24 }}
        title={<Space><ApiOutlined /><span>API key webhook sàn (FR-SIM-01)</span></Space>}
      >
        <Typography.Paragraph type="secondary">
          Sàn gọi <code>POST /api/v1/webhooks/{'{shopee|tiktok}'}</code> kèm header <code>X-Api-Key</code>.
          Hệ thống chỉ lưu bản băm của key; key chỉ hiện <strong>một lần</strong> ngay sau khi sinh.
          Sinh key mới thì key cũ của sàn đó hết hiệu lực.
        </Typography.Paragraph>

        {issued && (
          <Alert
            type="success"
            showIcon
            closable
            onClose={() => setIssued(null)}
            style={{ marginBottom: 16 }}
            message={`Key mới cho ${CHANNEL_LABEL[issued.channel]} - hãy sao chép ngay, sẽ không hiển thị lại`}
            description={<Typography.Text code copyable>{issued.apiKey}</Typography.Text>}
          />
        )}

        <Table<ChannelKeyView>
          rowKey="channel"
          loading={keysLoading}
          pagination={false}
          dataSource={keys}
          locale={{ emptyText: 'Chưa có dữ liệu' }}
          columns={[
            { title: 'Sàn', dataIndex: 'channel', render: (c: WebhookChannel) => CHANNEL_LABEL[c] },
            {
              title: 'Trạng thái',
              dataIndex: 'configured',
              render: (configured: boolean) => configured
                ? <Tag color="green">Đã có key</Tag>
                : <Tag>Chưa có key</Tag>,
            },
            {
              title: 'Ngày sinh key',
              dataIndex: 'createdAt',
              render: (v: string | null) => (v ? new Date(v).toLocaleString('vi-VN') : '—'),
            },
            ...(supportsDefaultBranch
              ? [{
                  title: 'Chi nhánh mặc định',
                  dataIndex: 'defaultBranchId',
                  render: (id?: string | null) => branchName(id),
                }]
              : []),
            {
              title: '',
              key: 'action',
              render: (_: unknown, row: ChannelKeyView) => row.configured ? (
                <Space wrap>
                  <Popconfirm
                    title="Sinh key mới?"
                    description="Key hiện tại của sàn này sẽ hết hiệu lực ngay."
                    okText="Sinh key mới"
                    cancelText="Hủy"
                    onConfirm={() => handleIssue(row.channel)}
                  >
                    <Button loading={issuing === row.channel} disabled={revoking === row.channel}>Sinh lại key</Button>
                  </Popconfirm>
                  <Popconfirm
                    title={`Thu hồi API key của ${CHANNEL_LABEL[row.channel]}?`}
                    description="Key hiện tại sẽ bị vô hiệu hóa ngay lập tức và sàn không thể gửi webhook cho tới khi sinh key mới."
                    okText="Thu hồi"
                    cancelText="Hủy"
                    okButtonProps={{ danger: true }}
                    onConfirm={() => handleRevoke(row.channel)}
                  >
                    <Button danger icon={<DeleteOutlined />} loading={revoking === row.channel} disabled={issuing === row.channel}>
                      Thu hồi key
                    </Button>
                  </Popconfirm>
                </Space>
              ) : (
                <Button type="primary" loading={issuing === row.channel} onClick={() => handleIssue(row.channel)}>
                  Sinh key
                </Button>
              ),
            },
          ]}
        />
      </Card>
    </div>
  )
}
