import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ExperimentOutlined, ExportOutlined, SettingOutlined } from '@ant-design/icons';
import { Alert, Button, Dropdown, Input, Modal, Popover, Select, Space, Switch, Table, Tag, Tooltip, Typography, message } from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useAuth } from '@/hooks/useAuth';
import { request } from '@/utils/request';
import { useModelGenerationTest } from './useModelGenerationTest';
import type { Provider } from './types';
import OfficialRelayUsageDialog from './OfficialRelayUsageDialog';
import OfficialRelayDirectoryDialog from './OfficialRelayDirectoryDialog';
import type { ModelPoolBindingMode } from './ModelPoolBindingModal';

type Reason = 'OWNER_DISABLED' | 'PROVIDER_DISABLED' | 'KEY_INVALID' | 'NO_KEY' | 'NOT_AUTHORIZED' | 'UNMATCHED'
  | 'MODEL_DISABLED' | 'OFF' | 'UNBOUND' | 'ACTIVE' | 'PRICE_REQUIRED';

export interface RelayRow {
  modelId?: string;
  providerId?: string;
  modelCode?: string;
  upstreamModel: string;
  name: string;
  owner?: string;
  kind: string;
  selected: boolean;
  displayed: boolean;
  authorized: boolean;
  version: number;
  reason: Reason;
  capabilities?: { code: string; label?: string; available: boolean; reason?: string; checked?: string }[];
}

interface Catalog {
  enabled: boolean;
  keyHint?: string;
  syncedAt?: string;
  restoreCount: number;
  rows: RelayRow[];
  baseUrl?: string;
}

const relayStatuses: Record<Reason, string> = {
  OWNER_DISABLED: '中转未生效',
  PROVIDER_DISABLED: '中转服务未开启',
  NO_KEY: '请连接中转站',
  KEY_INVALID: '中转 Key 无效',
  NOT_AUTHORIZED: '当前 Key 未授权',
  UNMATCHED: '待匹配原模型',
  MODEL_DISABLED: '模型未启用',
  OFF: '未使用中转',
  UNBOUND: '已开启 · 尚未绑定业务',
  ACTIVE: '已使用中转',
  PRICE_REQUIRED: '请配置模型 SKU',
};
const categories = [
  { value: 'all', label: '全部类型' },
  { value: 'OWN', label: 'Relay独有' },
  { value: 'OFFICIAL', label: '官转' },
  { value: 'CLOUD', label: '云厂商' },
  { value: 'UNMATCHED', label: '待匹配' },
];
const rowKey = (row: RelayRow) => row.modelId || row.upstreamModel;

export default function OfficialRelayTable({ provider, visible, onToggle, onLocateOwner, onEdit, onEditProvider, onOpenPoolBinding, poolBindingLoading, revision, onRoutingChanged }: {
  provider: Provider;
  visible: boolean;
  onToggle: (provider: Provider, enabled: boolean) => Promise<void>;
  onRoutingChanged: () => void;
  onLocateOwner: (id: string) => void;
  onEdit: (row: RelayRow) => Promise<void>;
  onEditProvider: () => Promise<void>;
  onOpenPoolBinding: (row: RelayRow, mode: ModelPoolBindingMode) => Promise<void>;
  poolBindingLoading: boolean;
  revision: number;
}) {
  const { hasPermi } = useAuth();
  const canTest = hasPermi('system:config:test');
  const modelTest = useModelGenerationTest();
  const canManage = hasPermi('aid:aidprovider:edit');
  const canReadUsage = hasPermi('aid:aidprovider:query');
  const canActivate = canManage && hasPermi('aid:aidmodel:edit');
  const canEdit = hasPermi('aid:aidmodel:query') && hasPermi('aid:aidmodel:edit');
  const canEditPools = hasPermi('aid:aidmodel:query') && hasPermi('aid:funcconfig:edit');
  const [catalog, setCatalog] = useState<Catalog>();
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [busy, setBusy] = useState<string>();
  const [keyword, setKeyword] = useState('');
  const [category, setCategory] = useState('all');
  const [keyOpen, setKeyOpen] = useState(false);
  const [keyInput, setKeyInput] = useState('');
  const [directoryOpen, setDirectoryOpen] = useState(false);
  const [usageOpen, setUsageOpen] = useState(false);
  const switchArea = useRef<HTMLDivElement>(null);
  const activeOperation = useRef(false);
  const focusKey = useRef<string>();
  const readSequence = useRef(0);
  const endpoint = '/aid/official-relay/' + provider.id;

  const read = useCallback(async () => {
    const sequence = ++readSequence.current;
    setLoading(true);
    try {
      const res: any = await request({ url: endpoint + '/catalog', method: 'get' });
      if (sequence === readSequence.current) {
        setCatalog(res.data);
        setError(false);
      }
    } catch {
      if (sequence === readSequence.current) setError(true);
    } finally {
      if (sequence === readSequence.current) setLoading(false);
    }
  }, [endpoint]);

  useEffect(() => {
    if (visible) void read();
    else {
      setKeyOpen(false);
      setDirectoryOpen(false);
      setUsageOpen(false);
      setKeyInput('');
    }
  }, [visible, read, revision, provider.status]);

  useEffect(() => {
    if (!visible || !focusKey.current) return;
    const editButton = [...document.querySelectorAll<HTMLButtonElement>('[data-relay-edit]')]
      .find((button) => button.dataset.relayEdit === focusKey.current);
    editButton?.focus();
  }, [visible, catalog]);

  useEffect(() => () => {
    ++readSequence.current;
  }, []);

  const run = async (action: string, work: () => Promise<void>) => {
    if (activeOperation.current) return;
    activeOperation.current = true;
    setBusy(action);
    try {
      await work();
    } catch (cause: any) {
      message.error(cause?.message || '操作未完成，请刷新后重试');
    } finally {
      activeOperation.current = false;
      setBusy(undefined);
    }
  };

  const setSelection = (row: RelayRow, selected: boolean, activate = false) => void run(rowKey(row), async () => {
    try {
      await request({
        url: endpoint + '/selection', method: 'put',
        data: { modelId: row.modelId, expectedVersion: row.version, selected, activate },
      });
      onRoutingChanged();
      message.success('中转设置已保存');
    } finally {
      await read();
    }
  });

  const syncDirectory = () => run('sync', async () => {
    await request({ url: endpoint + '/sync', method: 'post' });
    onRoutingChanged();
    await read();
  });

  const enabled = provider.status === '0';
  const testAction = (row: RelayRow) => {
    if (!canTest) return null;
    const ability = row.capabilities?.find((item) => item.available);
    const routed = enabled && row.modelId && row.selected && row.authorized
      && (row.reason === 'ACTIVE' || row.reason === 'UNBOUND');
    const reason = !enabled ? '中转服务未开启' : !routed ? relayStatuses[row.reason]
      : row.kind !== 'OWN' && !ability ? '原模型没有已启用的中转能力' : undefined;
    return (
      <Tooltip title={reason}>
        <span><Button type="link" size="small" icon={<ExperimentOutlined />} aria-label={row.name + '测试'}
          loading={modelTest.testingId != null && modelTest.testingId === row.modelId}
          disabled={!!reason || !!busy || modelTest.busy}
          onClick={() => void modelTest.handleTestModel({
            id: row.modelId, modelName: row.name, capabilityCode: row.kind === 'OWN' ? undefined : ability?.code,
          })}>测试</Button></span>
      </Tooltip>
    );
  };
  const columns: ColumnsType<RelayRow> = [
    {
      title: '模型', key: 'model', render: (_, row) => (
        <Space direction="vertical" size={0}>
          <Typography.Text strong>{row.name}</Typography.Text>
          <Typography.Text type="secondary">{row.modelCode || row.upstreamModel}</Typography.Text>
        </Space>
      ),
    },
    { title: '归属厂商', key: 'owner', render: (_, row) => row.owner || '待匹配' },
    {
      title: '使用中转', key: 'selected', render: (_, row) => (
        <Switch aria-label={row.name + '使用中转'} checked={row.selected}
          disabled={!canManage || !enabled || (!['ACTIVE', 'OFF', 'UNBOUND'].includes(row.reason) && !(row.selected && row.reason === 'OWNER_DISABLED')) || !!busy}
          loading={busy === rowKey(row)} onChange={(value) => setSelection(row, value)} />
      ),
    },
    {
      title: '中转状态', key: 'reason', render: (_, row) => {
        const abilities = row.capabilities || [];
        const enabledAbilities = abilities.filter((item) => item.available).length;
        const selected = row.reason === 'ACTIVE' || row.reason === 'UNBOUND';
        return <Space wrap>
          <Tag color={row.reason === 'ACTIVE' ? 'green' : (row.reason === 'UNBOUND' || (row.reason === 'OWNER_DISABLED' && row.selected)) ? 'gold' : undefined}>
            {row.reason === 'OWNER_DISABLED' && !row.selected ? '未使用中转' : selected && abilities.length > 0 && enabledAbilities === 0 ? '原模型能力未启用' : relayStatuses[row.reason]}
          </Tag>
          {row.reason === 'OWNER_DISABLED' && <Typography.Text type="secondary">{row.owner} 官方厂商已关闭</Typography.Text>}
          {abilities.length > 0 && (
            <Popover trigger="click" title="原模型能力" content={
              <Space direction="vertical" style={{ maxWidth: 400 }}>
                {abilities.map((item) => <div key={item.code}>
                  <Typography.Text strong>{item.label || item.code}</Typography.Text>
                  <div>
                    {(item.checked || !item.available) && <Tag color={item.checked ? 'orange' : undefined}>
                      {item.checked ? '最近测试失败' : '原模型配置未启用'}
                    </Tag>}
                    {(item.checked || item.reason) && <Typography.Text type="secondary">{item.checked || item.reason}</Typography.Text>}
                  </div>
                </div>)}
              </Space>
            }>
              <Button size="small" type="link" aria-label={row.name + '中转能力'}>
                能力 {abilities.length}
              </Button>
            </Popover>
          )}
          {!enabled && canManage && <Button type="link" size="small" onClick={() => {
            switchArea.current?.scrollIntoView({ block: 'nearest' });
            switchArea.current?.querySelector('button')?.focus();
          }}>去开启</Button>}
          {row.reason === 'MODEL_DISABLED' && canActivate && (
            <Button type="link" size="small" disabled={!!busy} onClick={() => setSelection(row, true, true)}>
              启用并使用中转
            </Button>
          )}
        </Space>;
      },
    },
    {
      title: '操作', key: 'edit', render: (_, row) => (
        <Space size={4} wrap>
          {row.reason === 'OWNER_DISABLED' && row.providerId && canManage && (
            <Button size="small" onClick={() => onLocateOwner(row.providerId!)}>去开启厂商</Button>
          )}
          <Button type="link" size="small" data-relay-edit={rowKey(row)}
            disabled={!row.modelId || !canEdit || !!busy} onClick={() => void run(rowKey(row), async () => {
              focusKey.current = rowKey(row);
              await onEdit(row);
            })}>编辑</Button>
          {testAction(row)}
          {row.kind === 'OWN' && row.modelId && row.providerId === String(provider.id) && canEditPools &&
            <Dropdown trigger={['click']} menu={{
              items: [{ key: 'bind', label: '绑定模型池' }, { key: 'unbind', label: '移出模型池' }],
              onClick: ({ key }) => void run(rowKey(row), () => onOpenPoolBinding(row, key === 'bind' ? 'bind' : 'unbind')),
            }}>
              <Button type="link" size="small" disabled={!!busy || poolBindingLoading} aria-label={row.name + '模型池'}>
                模型池
              </Button>
            </Dropdown>}
        </Space>
      ),
    },
  ];

  const term = keyword.trim().toLocaleLowerCase();
  const rows = (catalog?.rows || []).filter((row) => (row.kind === 'OWN' || row.displayed || row.selected)
    && (category === 'all' || row.kind === category)
    && (!term || [row.name, row.owner, row.modelCode, row.upstreamModel].some((item) => item?.toLocaleLowerCase().includes(term))));
  return (
    <section className="aimanage-content" hidden={!visible} aria-label="Relay官方中转" style={{ display: visible ? undefined : 'none', flex: 1, minWidth: 0, overflow: 'auto' }}>
      <Space direction="vertical" size="middle" style={{ width: '100%', padding: 20 }}>
        <Space wrap size="middle">
          <img src={provider.logoUrl || '/brand-icons/visual_aid_official.png'} width={32} height={32} alt="" style={{ borderRadius: 8 }} />
          <Typography.Text strong>{provider.providerName}</Typography.Text>
          <div ref={switchArea}>
            <Switch aria-label="Relay中转总开关" checked={enabled} disabled={!canManage || !!busy}
              loading={busy === 'switch'} onChange={(value) => void run('switch', async () => {
                await onToggle(provider, value);
                onRoutingChanged();
              })} />
          </div>
          {!enabled && catalog != null && <Typography.Text type="secondary">开启后恢复 {catalog.restoreCount} 个已选型号</Typography.Text>}
          <Button disabled={!canManage || !!busy} onClick={() => setKeyOpen(true)}>管理 Key</Button>
          <Button disabled={!catalog?.keyHint || !!busy} onClick={() => {
            setDirectoryOpen(true);
            if (canManage) void syncDirectory();
          }}>同步目录</Button>
          <Button disabled={!canReadUsage || !catalog?.keyHint || !!busy}
            onClick={() => setUsageOpen(true)}>额度与用量</Button>
          {canManage && hasPermi('aid:aidprovider:query') && <Button icon={<SettingOutlined />} disabled={!!busy}
            loading={busy === 'editProvider'} onClick={() => void run('editProvider', onEditProvider)}>
            编辑供应商
          </Button>}
          {catalog?.baseUrl?.startsWith('https://') && <Button type="link" icon={<ExportOutlined />}
            href={catalog.baseUrl} target="_blank" rel="noopener noreferrer">访问中转站</Button>}
        </Space>
        {error && <Alert type="warning" showIcon message="目录读取失败"
          action={<Button size="small" onClick={read}>重试</Button>} />}
        <Space wrap>
          <Input.Search aria-label="搜索中转模型" placeholder="搜索模型或归属厂商" allowClear
            value={keyword} onChange={(event) => setKeyword(event.target.value)} />
          <Select aria-label="模型来源" value={category} onChange={setCategory} options={categories} />
          {catalog?.syncedAt && <Typography.Text type="secondary">目录同步时间 {new Date(catalog.syncedAt).toLocaleString()}</Typography.Text>}
        </Space>
        <Table size="middle" columns={columns} rowKey={rowKey} dataSource={rows} loading={loading}
          pagination={{ pageSize: 20, hideOnSinglePage: true }} />
      </Space>
      <Modal title="管理Relay Key" open={keyOpen && visible} confirmLoading={busy === 'key'} destroyOnClose
        okText="验证并保存" okButtonProps={{ disabled: !keyInput.trim() }}
        onCancel={() => { setKeyInput(''); setKeyOpen(false); }}
        onOk={() => void run('key', async () => {
          await request({ url: endpoint + '/credential', method: 'put',
            data: { apiKey: keyInput.trim() }, headers: { repeatSubmit: false } });
          onRoutingChanged();
          setKeyOpen(false);
          setKeyInput('');
          await read();
          message.success('中转 Key 已验证');
        })}>
        <Space direction="vertical" style={{ width: '100%' }}>
          {catalog?.keyHint && <Typography.Text type="secondary">当前 Key {catalog.keyHint}</Typography.Text>}
          <Input.Password aria-label="Relay模型 Key" autoComplete="off" value={keyInput}
            placeholder="输入Relay中转站的模型 Key" onChange={(event) => setKeyInput(event.target.value)} />
        </Space>
      </Modal>
      {directoryOpen && visible && <OfficialRelayDirectoryDialog
        rows={catalog?.rows ?? []} canManage={canManage} busy={busy === 'sync' || busy === 'display'}
        onClose={() => setDirectoryOpen(false)}
        onSync={syncDirectory}
        onSave={(changes) => run('display', async () => {
          await request({ url: endpoint + '/display', method: 'put', data: { changes } });
          await read();
          setDirectoryOpen(false);
          message.success('目录展示已保存');
        })} />}
      {visible && modelTest.dialogs}
      <OfficialRelayUsageDialog open={usageOpen && visible && canReadUsage} endpoint={endpoint}
        keyHint={catalog?.keyHint} onClose={() => setUsageOpen(false)} />
    </section>
  );
}
