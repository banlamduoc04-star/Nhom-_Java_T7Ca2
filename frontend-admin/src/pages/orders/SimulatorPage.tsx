import { useCallback, useEffect, useMemo, useState } from 'react'
import {
  Alert, Button, Card, Col, Form, Input, InputNumber, Modal, Progress, Row,
  Segmented, Select, Space, Statistic, Table, Tabs, Tag, Typography, message,
} from 'antd'
import {
  CheckCircleOutlined, CloseCircleOutlined, EyeOutlined, FireOutlined,
  HistoryOutlined, MinusCircleOutlined, PlayCircleOutlined, PlusOutlined,
  SendOutlined, SyncOutlined,
} from '@ant-design/icons'
import type { AxiosError } from 'axios'
import type { ColumnsType } from 'antd/es/table'
import { branchApi, orderApi, simulatorApi, skuApi } from '../../api/services'
import { errorText } from '../../api/client'
import ChannelTag from '../../components/ChannelTag'
import type {
  Branch, OrderView, SimulationResult, SkuSearchItem,
  WebhookChannel, WebhookEventLog,
} from '../../api/types'
import { palette } from '../../theme'

interface SimulateFormValues {
  branchId: string
  channel: WebhookChannel
  skuId: string
  orderCount: number
  quantityPerOrder: number
}

interface WebhookItemInput {
  skuId?: string
  quantity?: number
}

interface WebhookFormValues {
  channel: WebhookChannel
  apiKey: string
  externalOrderId: string
  branchId: string
  customerName?: string
  customerPhone?: string
  shippingAddress?: string
  items: WebhookItemInput[]
  cancelOrderId?: string
  cancelReason?: string
}

type WebhookPreset = 'SHOPEE_ORDER' | 'TIKTOK_ORDER' | 'CANCEL_ORDER'

interface ApiErrorPayload {
  errorCode?: string
  message?: string
}

function extractApiError(err: unknown): { errorCode: string | null; message: string } {
  const data = (err as AxiosError<ApiErrorPayload>)?.response?.data
  return {
    errorCode: data?.errorCode ?? null,
    message: errorText(err),
  }
}

const LOG_STATUS_COLOR: Record<string, string> = {
  SUCCESS: 'success',
  PROCESSED: 'success',
  FAILED: 'error',
  DUPLICATE: 'warning',
}

export default function SimulatorPage() {
  const [branches, setBranches] = useState<Branch[]>([])
  const [skus, setSkus] = useState<SkuSearchItem[]>([])
  const [recentOrders, setRecentOrders] = useState<OrderView[]>([])

  // State cho Flash Sale
  const [simLoading, setSimLoading] = useState(false)
  const [simResult, setSimResult] = useState<SimulationResult | null>(null)

  // State cho Webhook Simulator
  const [preset, setPreset] = useState<WebhookPreset>('SHOPEE_ORDER')
  const [webhookLoading, setWebhookLoading] = useState(false)
  const [webhookResult, setWebhookResult] = useState<OrderView | { error: string } | null>(null)

  // State cho Lịch sử nhận Webhook (webhook_event)
  const [logs, setLogs] = useState<WebhookEventLog[]>([])
  const [sessionLogs, setSessionLogs] = useState<WebhookEventLog[]>([])
  const [logsLoading, setLogsLoading] = useState(false)
  const [logsTotal, setLogsTotal] = useState(0)
  const [logsPage, setLogsPage] = useState(1)
  const [logChannelFilter, setLogChannelFilter] = useState<WebhookChannel | undefined>()
  const [logStatusFilter, setLogStatusFilter] = useState<string | undefined>()
  const [usingSessionFallback, setUsingSessionFallback] = useState(false)
  const [payloadModalLog, setPayloadModalLog] = useState<WebhookEventLog | null>(null)

  const [simForm] = Form.useForm<SimulateFormValues>()
  const [webhookForm] = Form.useForm<WebhookFormValues>()
  const watchedWebhook = Form.useWatch([], webhookForm)

  const loadBranches = useCallback(async () => {
    try {
      const bs = await branchApi.list()
      setBranches(bs)
    } catch (err) {
      message.error(errorText(err))
    }
  }, [])

  const loadInitialSkus = useCallback(async () => {
    try {
      const res = await skuApi.search({ status: 'ACTIVE', size: 20 })
      setSkus(res.content)
    } catch {
      // Bỏ qua nếu chưa có SKU
    }
  }, [])

  const loadRecentChannelOrders = useCallback(async () => {
    try {
      const [shopee, tiktok] = await Promise.all([
        orderApi.list({ channel: 'SHOPEE', size: 15 }),
        orderApi.list({ channel: 'TIKTOK', size: 15 }),
      ])
      const cancellable = [...shopee.content, ...tiktok.content].filter((o) =>
        ['DRAFT', 'RESERVED', 'CONFIRMED'].includes(o.status),
      )
      setRecentOrders(cancellable)
    } catch {
      // Bỏ qua nếu chưa có đơn
    }
  }, [])

  const loadWebhookLogs = useCallback(async () => {
    setLogsLoading(true)
    try {
      const page = await simulatorApi.webhookEvents({
        channel: logChannelFilter,
        status: logStatusFilter,
        page: logsPage - 1,
        size: 10,
      })
      setLogs(page.content)
      setLogsTotal(page.totalElements)
      setUsingSessionFallback(false)
    } catch (err) {
      const status = (err as AxiosError)?.response?.status
      if (status === 401 || status === 404 || status === 405 || status === 501) {
        setUsingSessionFallback(true)
      } else {
        message.error(errorText(err))
      }
    } finally {
      setLogsLoading(false)
    }
  }, [logChannelFilter, logStatusFilter, logsPage])

  useEffect(() => {
    loadBranches()
    loadInitialSkus()
    loadRecentChannelOrders()
  }, [loadBranches, loadInitialSkus, loadRecentChannelOrders])

  useEffect(() => {
    loadWebhookLogs()
  }, [loadWebhookLogs])

  const handleSearchSku = async (keyword: string) => {
    try {
      const res = await skuApi.search({ keyword, status: 'ACTIVE', size: 20 })
      setSkus((prev) => {
        const merged = new Map(prev.map((item) => [item.id, item]))
        res.content.forEach((item) => merged.set(item.id, item))
        return [...merged.values()]
      })
    } catch (err) {
      message.error(errorText(err))
    }
  }

  const applyPreset = (nextPreset: WebhookPreset) => {
    setPreset(nextPreset)
    setWebhookResult(null)
    const suffix = Date.now().toString().slice(-6)
    const firstSkuId = skus[0]?.id
    if (nextPreset === 'SHOPEE_ORDER') {
      webhookForm.setFieldsValue({
        channel: 'SHOPEE',
        externalOrderId: `SPX-${suffix}`,
        customerName: 'Nguyễn Thị Bích',
        customerPhone: '0988776655',
        shippingAddress: '123 Đường Hai Bà Trưng, Quận 1, TP.HCM',
        items: [{ skuId: firstSkuId, quantity: 1 }],
      })
    } else if (nextPreset === 'TIKTOK_ORDER') {
      webhookForm.setFieldsValue({
        channel: 'TIKTOK',
        externalOrderId: `TT-${suffix}`,
        customerName: 'Trần Minh Khang',
        customerPhone: '0912345678',
        shippingAddress: '45 Nguyễn Huệ, Quận 1, TP.HCM',
        items: [{ skuId: firstSkuId, quantity: 1 }],
      })
    } else {
      loadRecentChannelOrders()
      webhookForm.setFieldsValue({
        cancelReason: 'Khách yêu cầu hủy đơn trên sàn TMĐT',
      })
    }
  }

  const appendSessionLog = (entry: WebhookEventLog) => {
    setSessionLogs((prev) => [entry, ...prev])
  }

  // 1. XỬ LÝ CHẠY FLASH SALE (ĐA LUỒNG)
  const handleRunSimulation = async (values: SimulateFormValues) => {
    setSimLoading(true)
    setSimResult(null)
    try {
      const result = await simulatorApi.simulate({
        branchId: values.branchId,
        channel: values.channel,
        skuId: values.skuId,
        quantity: values.quantityPerOrder,
        orderCount: values.orderCount,
      })
      setSimResult(result)
      message.success(`Hoàn tất mô phỏng: ${result.successful}/${result.total} đơn thành công`)
    } catch (err) {
      message.error(errorText(err))
    } finally {
      setSimLoading(false)
    }
  }

  // 2. XỬ LÝ BẮN WEBHOOK SÀN TMĐT HOẶC GIẢ LẬP HỦY ĐƠN
  const handleSendWebhook = async (values: WebhookFormValues) => {
    setWebhookLoading(true)
    setWebhookResult(null)

    if (preset === 'CANCEL_ORDER') {
      const orderId = values.cancelOrderId
      const reason = values.cancelReason?.trim() || 'Hủy đơn từ giả lập Webhook sàn'
      if (!orderId) {
        message.warning('Vui lòng chọn đơn hàng cần giả lập hủy')
        setWebhookLoading(false)
        return
      }
      const target = recentOrders.find((o) => o.id === orderId)
      const cancelPayload = {
        event: 'ORDER_CANCELLED',
        channel: target?.channel ?? values.channel,
        orderId,
        externalOrderId: target?.externalOrderId ?? null,
        reason,
      }
      try {
        const updated = await orderApi.cancel(orderId, reason)
        setWebhookResult(updated)
        appendSessionLog({
          id: `local-${Date.now()}`,
          channel: (updated.channel === 'TIKTOK' ? 'TIKTOK' : 'SHOPEE'),
          externalOrderId: updated.externalOrderId ?? updated.code,
          status: 'SUCCESS',
          errorCode: null,
          errorMessage: `Đã hủy đơn ${updated.code}`,
          payload: cancelPayload,
          orderId: updated.id,
          createdAt: new Date().toISOString(),
        })
        message.success(`Đã giả lập hủy đơn ${updated.code} thành công`)
        loadRecentChannelOrders()
        loadWebhookLogs()
      } catch (err) {
        const parsed = extractApiError(err)
        setWebhookResult({ error: parsed.message })
        appendSessionLog({
          id: `local-${Date.now()}`,
          channel: (target?.channel === 'TIKTOK' ? 'TIKTOK' : 'SHOPEE'),
          externalOrderId: target?.externalOrderId ?? orderId,
          status: 'FAILED',
          errorCode: parsed.errorCode,
          errorMessage: parsed.message,
          payload: cancelPayload,
          orderId,
          createdAt: new Date().toISOString(),
        })
        message.error(parsed.message)
      } finally {
        setWebhookLoading(false)
      }
      return
    }

    const requestBody = {
      branchId: values.branchId,
      externalOrderId: values.externalOrderId,
      customerName: values.customerName,
      customerPhone: values.customerPhone,
      shippingAddress: values.shippingAddress,
      items: (values.items ?? []).map((i) => ({ skuId: i.skuId ?? '', quantity: i.quantity ?? 1 })),
    }

    try {
      const result = await simulatorApi.sendWebhook(values.channel, values.apiKey.trim(), requestBody)
      setWebhookResult(result)
      appendSessionLog({
        id: `local-${Date.now()}`,
        channel: values.channel,
        externalOrderId: values.externalOrderId,
        status: 'SUCCESS',
        errorCode: null,
        errorMessage: `Tạo đơn ${result.code}`,
        payload: requestBody,
        orderId: result.id,
        createdAt: new Date().toISOString(),
      })
      message.success(`Đã nhận webhook và tạo đơn hàng ${result.code}`)
      loadRecentChannelOrders()
      loadWebhookLogs()
    } catch (err) {
      const parsed = extractApiError(err)
      setWebhookResult({ error: parsed.message })
      appendSessionLog({
        id: `local-${Date.now()}`,
        channel: values.channel,
        externalOrderId: values.externalOrderId,
        status: parsed.errorCode === 'OD40902' ? 'DUPLICATE' : 'FAILED',
        errorCode: parsed.errorCode,
        errorMessage: parsed.message,
        payload: requestBody,
        orderId: null,
        createdAt: new Date().toISOString(),
      })
      message.error(parsed.message)
    } finally {
      setWebhookLoading(false)
    }
  }

  const payloadPreview = useMemo(() => {
    if (!watchedWebhook) return {}
    if (preset === 'CANCEL_ORDER') {
      const target = recentOrders.find((o) => o.id === watchedWebhook.cancelOrderId)
      return {
        event: 'ORDER_CANCELLED',
        channel: target?.channel ?? watchedWebhook.channel ?? 'SHOPEE',
        orderId: watchedWebhook.cancelOrderId ?? '<chọn đơn hàng>',
        externalOrderId: target?.externalOrderId ?? null,
        reason: watchedWebhook.cancelReason ?? 'Khách yêu cầu hủy đơn trên sàn TMĐT',
      }
    }
    return {
      branchId: watchedWebhook.branchId ?? '<chọn chi nhánh>',
      externalOrderId: watchedWebhook.externalOrderId ?? '',
      customerName: watchedWebhook.customerName,
      customerPhone: watchedWebhook.customerPhone,
      shippingAddress: watchedWebhook.shippingAddress,
      items: (watchedWebhook.items ?? []).map((i) => ({
        skuId: i?.skuId ?? '<chọn SKU>',
        quantity: i?.quantity ?? 1,
      })),
    }
  }, [watchedWebhook, preset, recentOrders])

  const filteredSessionLogs = useMemo(
    () =>
      sessionLogs.filter(
        (l) =>
          (!logChannelFilter || l.channel === logChannelFilter) &&
          (!logStatusFilter || l.status === logStatusFilter),
      ),
    [sessionLogs, logChannelFilter, logStatusFilter],
  )

  const displayedLogs = usingSessionFallback ? filteredSessionLogs : logs

  const logColumns: ColumnsType<WebhookEventLog> = [
    {
      title: 'Thời gian',
      dataIndex: 'createdAt',
      key: 'createdAt',
      width: 170,
      render: (t: string) => new Date(t).toLocaleString('vi-VN'),
    },
    {
      title: 'Sàn',
      dataIndex: 'channel',
      key: 'channel',
      width: 120,
      render: (ch: WebhookChannel) => <ChannelTag channel={ch} />,
    },
    {
      title: 'Mã đơn sàn',
      dataIndex: 'externalOrderId',
      key: 'externalOrderId',
      render: (v: string | null) => v ? <code>{v}</code> : '—',
    },
    {
      title: 'Trạng thái',
      dataIndex: 'status',
      key: 'status',
      width: 120,
      render: (st: string) => <Tag color={LOG_STATUS_COLOR[st] ?? 'default'}>{st}</Tag>,
    },
    {
      title: 'Mã lỗi / Kết quả',
      key: 'error',
      render: (_, r) => (
        <Space direction="vertical" size={2}>
          {r.errorCode && <Tag color="error">{r.errorCode}</Tag>}
          <span>{r.errorMessage ?? '—'}</span>
        </Space>
      ),
    },
    {
      title: 'Payload',
      key: 'action',
      width: 120,
      render: (_, r) => (
        <Button size="small" icon={<EyeOutlined />} onClick={() => setPayloadModalLog(r)}>
          Xem JSON
        </Button>
      ),
    },
  ]

  return (
    <div>
      <Typography.Title level={2} style={{ marginBottom: 16 }}>
        <FireOutlined style={{ color: palette.dangerText }} /> Bộ Giả Lập Đơn Hàng & Webhook Sàn TMĐT
      </Typography.Title>

      <Tabs
        defaultActiveKey="simulator"
        items={[
          {
            key: 'simulator',
            label: (
              <span><SendOutlined /> Giả lập Flash Sale & Webhook</span>
            ),
            children: (
              <Row gutter={24}>
                {/* CỘT TRÁI: FLASH SALE CONCURRENCY SIMULATOR */}
                <Col xs={24} lg={11}>
                  <Card title="1. Mô phỏng Đua đơn Flash Sale (Đa luồng)" style={{ height: '100%' }}>
                    <Alert
                      type="info"
                      showIcon
                      message="Kiểm thử Chống Bán Quá Tồn (Oversell Prevention)"
                      description="Hệ thống sẽ kích hoạt đồng thời N luồng giả lập cùng tranh chấp mua 1 mặt hàng SKU qua cơ chế SELECT FOR UPDATE sắp xếp theo sku_id để đảm bảo không deadlock và không bao giờ bán âm kho."
                      style={{ marginBottom: 16 }}
                    />

                    <Form
                      form={simForm}
                      layout="vertical"
                      onFinish={handleRunSimulation}
                      initialValues={{ channel: 'SHOPEE', orderCount: 20, quantityPerOrder: 1 }}
                    >
                      <Form.Item name="branchId" label="Chi nhánh kho bán" rules={[{ required: true, message: 'Chọn chi nhánh' }]}>
                        <Select placeholder="Chọn chi nhánh" options={branches.map((b) => ({ value: b.id, label: b.name }))} />
                      </Form.Item>

                      <Form.Item name="channel" label="Kênh sàn TMĐT" rules={[{ required: true }]}>
                        <Select
                          options={[
                            { value: 'SHOPEE', label: 'Shopee' },
                            { value: 'TIKTOK', label: 'TikTok Shop' },
                          ]}
                        />
                      </Form.Item>

                      <Form.Item name="skuId" label="Sản phẩm SKU thử thách" rules={[{ required: true, message: 'Chọn SKU' }]}>
                        <Select
                          showSearch
                          placeholder="Gõ mã hoặc tên SKU để tìm"
                          filterOption={false}
                          onSearch={handleSearchSku}
                          options={skus.map((s) => ({
                            value: s.id,
                            label: `${s.code} - ${s.productName} (Còn khả dụng: ${s.available})`,
                          }))}
                        />
                      </Form.Item>

                      <Row gutter={16}>
                        <Col span={12}>
                          <Form.Item name="orderCount" label="Số đơn đồng thời" rules={[{ required: true }]}>
                            <InputNumber min={1} max={100} style={{ width: '100%' }} />
                          </Form.Item>
                        </Col>
                        <Col span={12}>
                          <Form.Item name="quantityPerOrder" label="Số lượng mỗi đơn" rules={[{ required: true }]}>
                            <InputNumber min={1} max={50} style={{ width: '100%' }} />
                          </Form.Item>
                        </Col>
                      </Row>

                      <Button
                        type="primary"
                        danger
                        icon={<PlayCircleOutlined />}
                        htmlType="submit"
                        loading={simLoading}
                        block
                        size="large"
                      >
                        Chạy kiểm thử Flash Sale
                      </Button>
                    </Form>

                    {simResult && (
                      <div style={{
                        marginTop: 24,
                        padding: 20,
                        background: simResult.failed > 0 ? '#fff1f0' : '#f6ffed',
                        borderRadius: 8,
                        border: simResult.failed > 0 ? '1px solid #ffa39e' : '1px solid #b7eb8f',
                      }}>
                        <Typography.Title level={4} style={{ color: simResult.failed > 0 ? palette.dangerText : palette.successText, marginTop: 0 }}>
                          {simResult.failed > 0 ? '🔥 KẾT QUẢ FLASH SALE (ĐÃ CHẶN BÁN VƯỢT)' : '✅ KẾT QUẢ FLASH SALE'}
                        </Typography.Title>

                        <Row gutter={16} style={{ marginBottom: 16 }}>
                          <Col span={8}>
                            <Statistic title="Tổng yêu cầu" value={simResult.total} />
                          </Col>
                          <Col span={8}>
                            <Statistic title="Đơn giật thành công" value={simResult.successful} valueStyle={{ color: palette.successText }} prefix={<CheckCircleOutlined />} />
                          </Col>
                          <Col span={8}>
                            <Statistic title="Đơn bị chặn (Hết hàng)" value={simResult.failed} valueStyle={{ color: palette.dangerText }} prefix={<CloseCircleOutlined />} />
                          </Col>
                        </Row>

                        <div style={{ marginBottom: 8, display: 'flex', justifyContent: 'space-between' }}>
                          <span>Thời gian xử lý (Pessimistic Lock):</span>
                          <strong>{simResult.durationMs} ms</strong>
                        </div>
                        <Progress
                          percent={Math.round((simResult.successful / Math.max(simResult.total, 1)) * 100)}
                          status={simResult.failed > 0 ? 'exception' : 'success'}
                          strokeColor={{ '0%': '#108ee9', '100%': '#87d068' }}
                        />

                        {simResult.successfulOrderCodes.length > 0 && (
                          <div style={{ marginTop: 16 }}>
                            <Typography.Text strong>Mã đơn được tạo ({simResult.successfulOrderCodes.length}):</Typography.Text>
                            <div style={{ marginTop: 8, display: 'flex', flexWrap: 'wrap', gap: 6 }}>
                              {simResult.successfulOrderCodes.map((code) => (
                                <Tag key={code} color="success" style={{ fontSize: 14, padding: '4px 8px' }}>
                                  {code}
                                </Tag>
                              ))}
                            </div>
                          </div>
                        )}

                        {Object.keys(simResult.errorCounts).length > 0 && (
                          <div style={{ marginTop: 16, padding: 12, background: '#fff', borderLeft: '4px solid #cf1322' }}>
                            <strong>Mã lỗi trả về:</strong>
                            {Object.entries(simResult.errorCounts).map(([code, count]) => (
                              <p key={code} style={{ color: palette.dangerText, margin: '4px 0 0 0', fontFamily: 'monospace' }}>
                                {code}: {count} đơn
                              </p>
                            ))}
                          </div>
                        )}
                      </div>
                    )}
                  </Card>
                </Col>

                {/* CỘT PHẢI: WEBHOOK SIMULATOR ĐA SKU & HỦY ĐƠN */}
                <Col xs={24} lg={13}>
                  <Card title="2. Thử nghiệm Webhook Đa SKU & Sự kiện Sàn TMĐT" style={{ height: '100%' }}>
                    <div style={{ marginBottom: 16 }}>
                      <Typography.Text strong style={{ display: 'block', marginBottom: 8 }}>
                        Chọn mẫu kịch bản / Payload:
                      </Typography.Text>
                      <Segmented<WebhookPreset>
                        block
                        value={preset}
                        onChange={applyPreset}
                        options={[
                          { label: 'Đơn Shopee mẫu', value: 'SHOPEE_ORDER' },
                          { label: 'Đơn TikTok mẫu', value: 'TIKTOK_ORDER' },
                          { label: 'Giả lập sự kiện hủy đơn', value: 'CANCEL_ORDER' },
                        ]}
                      />
                    </div>

                    <Form
                      form={webhookForm}
                      layout="vertical"
                      onFinish={handleSendWebhook}
                      initialValues={{
                        channel: 'SHOPEE',
                        externalOrderId: `SPX-${Date.now().toString().slice(-6)}`,
                        customerName: 'Nguyễn Thị Bích',
                        customerPhone: '0988776655',
                        shippingAddress: '123 Đường Hai Bà Trưng, Quận 1, TP.HCM',
                        items: [{ skuId: undefined, quantity: 1 }],
                        cancelReason: 'Khách yêu cầu hủy đơn trên sàn TMĐT',
                      }}
                    >
                      {preset === 'CANCEL_ORDER' ? (
                        <>
                          <Alert
                            type="warning"
                            showIcon
                            message="Giả lập sự kiện hủy đơn từ sàn TMĐT"
                            description="Chọn đơn hàng Shopee/TikTok Shop đang mở (Nháp / Giữ hàng / Đã xác nhận) để giả lập sự kiện hủy đơn và tự động nhả/hoàn tồn kho."
                            style={{ marginBottom: 16 }}
                          />
                          <Form.Item
                            name="cancelOrderId"
                            label="Đơn hàng sàn cần hủy"
                            rules={[{ required: true, message: 'Chọn đơn hàng cần hủy' }]}
                          >
                            <Select
                              showSearch
                              placeholder="Chọn đơn Shopee / TikTok Shop đang xử lý"
                              optionFilterProp="label"
                              options={recentOrders.map((o) => ({
                                value: o.id,
                                label: `${o.code} (${o.channel}${o.externalOrderId ? ` - ${o.externalOrderId}` : ''}) — ${o.status}`,
                              }))}
                            />
                          </Form.Item>
                          <Form.Item
                            name="cancelReason"
                            label="Lý do hủy từ sàn"
                            rules={[{ required: true, whitespace: true, message: 'Nhập lý do hủy đơn' }]}
                          >
                            <Input.TextArea rows={2} placeholder="Khách đổi ý / Sàn tự hủy quá hạn..." />
                          </Form.Item>
                        </>
                      ) : (
                        <>
                          <Row gutter={16}>
                            <Col span={12}>
                              <Form.Item name="channel" label="Kênh Webhook" rules={[{ required: true }]}>
                                <Select
                                  options={[
                                    { value: 'SHOPEE', label: 'Shopee Webhook' },
                                    { value: 'TIKTOK', label: 'TikTok Shop Webhook' },
                                  ]}
                                />
                              </Form.Item>
                            </Col>
                            <Col span={12}>
                              <Form.Item name="externalOrderId" label="Mã đơn trên Sàn" rules={[{ required: true, message: 'Nhập mã đơn sàn' }]}>
                                <Input placeholder="Mã đơn sàn..." />
                              </Form.Item>
                            </Col>
                          </Row>

                          <Form.Item
                            name="apiKey"
                            label="API key webhook của sàn (header X-Api-Key)"
                            extra="Sinh key tại Cài đặt > API key webhook sàn. Key phải đúng sàn đã chọn."
                            rules={[{ required: true, whitespace: true, message: 'Nhập API key webhook' }]}
                          >
                            <Input.Password placeholder="oism_..." autoComplete="off" />
                          </Form.Item>

                          <Form.Item name="branchId" label="Chi nhánh kho xuất" rules={[{ required: true, message: 'Chọn chi nhánh' }]}>
                            <Select placeholder="Chọn chi nhánh" options={branches.map((b) => ({ value: b.id, label: b.name }))} />
                          </Form.Item>

                          <Row gutter={16}>
                            <Col span={12}>
                              <Form.Item name="customerName" label="Tên khách hàng">
                                <Input />
                              </Form.Item>
                            </Col>
                            <Col span={12}>
                              <Form.Item name="customerPhone" label="Số điện thoại">
                                <Input />
                              </Form.Item>
                            </Col>
                          </Row>

                          <Form.Item name="shippingAddress" label="Địa chỉ giao hàng">
                            <Input />
                          </Form.Item>

                          <Typography.Text strong style={{ display: 'block', marginBottom: 8 }}>
                            Danh sách sản phẩm trong đơn (items[])
                          </Typography.Text>
                          <Form.List name="items">
                            {(fields, { add, remove }) => (
                              <div style={{ marginBottom: 16 }}>
                                {fields.map(({ key, name, ...restField }) => (
                                  <Space key={key} style={{ display: 'flex', marginBottom: 8 }} align="baseline">
                                    <Form.Item
                                      {...restField}
                                      name={[name, 'skuId']}
                                      rules={[{ required: true, message: 'Chọn SKU' }]}
                                      style={{ width: 320, marginBottom: 0 }}
                                    >
                                      <Select
                                        showSearch
                                        placeholder="Tìm SKU theo mã hoặc tên"
                                        filterOption={false}
                                        onSearch={handleSearchSku}
                                        options={skus.map((s) => ({
                                          value: s.id,
                                          label: `${s.code} - ${s.productName} (Còn: ${s.available})`,
                                        }))}
                                      />
                                    </Form.Item>
                                    <Form.Item
                                      {...restField}
                                      name={[name, 'quantity']}
                                      rules={[{ required: true, type: 'number', min: 1, message: 'SL ≥ 1' }]}
                                      style={{ marginBottom: 0 }}
                                    >
                                      <InputNumber min={1} precision={0} placeholder="SL" style={{ width: 90 }} />
                                    </Form.Item>
                                    {fields.length > 1 && (
                                      <Button
                                        type="text"
                                        danger
                                        icon={<MinusCircleOutlined />}
                                        aria-label="Xóa dòng sản phẩm"
                                        onClick={() => remove(name)}
                                      />
                                    )}
                                  </Space>
                                ))}
                                <Button type="dashed" icon={<PlusOutlined />} onClick={() => add({ skuId: undefined, quantity: 1 })} block>
                                  Thêm dòng sản phẩm
                                </Button>
                              </div>
                            )}
                          </Form.List>
                        </>
                      )}

                      <Button
                        type="primary"
                        icon={<SendOutlined />}
                        htmlType="submit"
                        loading={webhookLoading}
                        block
                        size="large"
                      >
                        {preset === 'CANCEL_ORDER' ? 'Thực thi giả lập hủy đơn' : 'Bắn Webhook mô phỏng'}
                      </Button>
                    </Form>

                    <div style={{ marginTop: 16 }}>
                      <Typography.Text strong>Xem trước Payload JSON:</Typography.Text>
                      <pre style={{ background: '#f8fafc', padding: 10, borderRadius: 6, border: '1px solid #e2e8f0', overflowX: 'auto', fontSize: 12, maxHeight: 160, marginTop: 6 }}>
                        {JSON.stringify(payloadPreview, null, 2)}
                      </pre>
                    </div>

                    {webhookResult !== null && webhookResult !== undefined && (
                      <div style={{ marginTop: 16, padding: 16, background: '#fafafa', borderRadius: 8 }}>
                        <Typography.Title level={5} style={{ marginTop: 0 }}>Phản hồi từ API:</Typography.Title>
                        <pre style={{ background: '#f0f0f0', padding: 12, borderRadius: 4, overflowX: 'auto', fontSize: 12, maxHeight: 200, marginBottom: 0 }}>
                          {JSON.stringify(webhookResult, null, 2)}
                        </pre>
                      </div>
                    )}
                  </Card>
                </Col>
              </Row>
            ),
          },
          {
            key: 'logs',
            label: (
              <span><HistoryOutlined /> Lịch sử nhận Webhook (webhook_event)</span>
            ),
            children: (
              <Card
                title="Nhật ký sự kiện Webhook (webhook_event)"
                extra={(
                  <Button icon={<SyncOutlined />} onClick={loadWebhookLogs} loading={logsLoading}>
                    Làm mới
                  </Button>
                )}
              >
                {usingSessionFallback && (
                  <Alert
                    type="info"
                    showIcon
                    style={{ marginBottom: 16 }}
                    message="Đang hiển thị nhật ký phiên làm việc hiện tại"
                    description="Endpoint /api/v1/webhooks/events chưa được kích hoạt trên máy chủ. Mọi webhook bạn gửi từ tab Giả lập sẽ được ghi nhận tại đây kèm trạng thái, mã lỗi và payload."
                  />
                )}

                <Space wrap style={{ marginBottom: 16 }}>
                  <Select
                    allowClear
                    placeholder="Lọc theo sàn"
                    style={{ width: 170 }}
                    value={logChannelFilter}
                    onChange={(v) => { setLogChannelFilter(v); setLogsPage(1) }}
                    options={[
                      { value: 'SHOPEE', label: 'Shopee' },
                      { value: 'TIKTOK', label: 'TikTok Shop' },
                    ]}
                  />
                  <Select
                    allowClear
                    placeholder="Lọc theo trạng thái"
                    style={{ width: 180 }}
                    value={logStatusFilter}
                    onChange={(v) => { setLogStatusFilter(v); setLogsPage(1) }}
                    options={[
                      { value: 'SUCCESS', label: 'SUCCESS (Thành công)' },
                      { value: 'PROCESSED', label: 'PROCESSED (Đã xử lý)' },
                      { value: 'DUPLICATE', label: 'DUPLICATE (Trùng đơn)' },
                      { value: 'FAILED', label: 'FAILED (Lỗi)' },
                    ]}
                  />
                </Space>

                <Table<WebhookEventLog>
                  rowKey="id"
                  loading={logsLoading}
                  dataSource={displayedLogs}
                  columns={logColumns}
                  locale={{ emptyText: 'Chưa có sự kiện webhook nào được ghi nhận' }}
                  pagination={
                    usingSessionFallback
                      ? { pageSize: 10, hideOnSinglePage: true }
                      : {
                          current: logsPage,
                          pageSize: 10,
                          total: logsTotal,
                          onChange: setLogsPage,
                          showTotal: (t) => `Tổng ${t} sự kiện`,
                        }
                  }
                />
              </Card>
            ),
          },
        ]}
      />

      <Modal
        open={payloadModalLog !== null}
        title={`Chi tiết Payload Webhook — ${payloadModalLog?.channel ?? ''} (${payloadModalLog?.externalOrderId ?? '—'})`}
        onCancel={() => setPayloadModalLog(null)}
        footer={<Button onClick={() => setPayloadModalLog(null)}>Đóng</Button>}
        width={680}
      >
        {payloadModalLog && (
          <Space direction="vertical" style={{ width: '100%' }}>
            <div>
              <strong>Trạng thái:</strong>{' '}
              <Tag color={LOG_STATUS_COLOR[payloadModalLog.status] ?? 'default'}>{payloadModalLog.status}</Tag>
              {payloadModalLog.errorCode && <Tag color="error">{payloadModalLog.errorCode}</Tag>}
            </div>
            {payloadModalLog.errorMessage && (
              <div><strong>Thông báo:</strong> {payloadModalLog.errorMessage}</div>
            )}
            <pre style={{ background: '#f8fafc', padding: 12, borderRadius: 6, border: '1px solid #e2e8f0', overflowX: 'auto', fontSize: 12, maxHeight: 380 }}>
              {JSON.stringify(payloadModalLog.payload, null, 2)}
            </pre>
          </Space>
        )}
      </Modal>
    </div>
  )
}
