export interface AssetTreeNode {
  id: string;
  parentId: string | null;
  assetCode: string;
  assetName: string;
  children: AssetTreeNode[];
  directTagCount: number;
  totalTagCount: number;
}

export function buildAssetTree(assets: any[], tags: any[], pruneEmpty = true): AssetTreeNode[] {
  const countByAsset = new Map<string, number>();
  for (const t of tags) {
    if (t.assetId) {
      countByAsset.set(t.assetId, (countByAsset.get(t.assetId) || 0) + 1);
    }
  }

  const map = new Map<string, AssetTreeNode>();
  for (const a of assets) {
    map.set(a.id, {
      id: a.id,
      parentId: a.parentId || null,
      assetCode: a.assetCode,
      assetName: a.assetName,
      children: [],
      directTagCount: countByAsset.get(a.id) || 0,
      totalTagCount: 0
    });
  }

  const roots: AssetTreeNode[] = [];
  for (const node of map.values()) {
    if (node.parentId && map.has(node.parentId)) {
      map.get(node.parentId)!.children.push(node);
    } else {
      roots.push(node);
    }
  }

  function calcTotal(n: AssetTreeNode, visited = new Set<string>()): number {
    if (visited.has(n.id)) return 0;
    visited.add(n.id);
    if (pruneEmpty) {
      n.children = n.children.filter((c) => calcTotal(c, visited) > 0);
      n.totalTagCount = n.directTagCount + n.children.reduce((s, c) => s + c.totalTagCount, 0);
    } else {
      n.totalTagCount = n.directTagCount + n.children.reduce((s, c) => s + calcTotal(c, visited), 0);
    }
    return n.totalTagCount;
  }

  return pruneEmpty ? roots.filter((r) => calcTotal(r) > 0) : (roots.forEach((r) => calcTotal(r)), roots);
}

export function collectDescendantIds(tree: AssetTreeNode[], targetId: string): Set<string> {
  const ids = new Set<string>();
  if (!targetId) return ids;

  const collect = (node: AssetTreeNode) => {
    if (ids.has(node.id)) return;
    ids.add(node.id);
    node.children.forEach(collect);
  };

  const findAndCollect = (nodes: AssetTreeNode[]): boolean => {
    for (const n of nodes) {
      if (n.id === targetId) {
        collect(n);
        return true;
      }
      if (findAndCollect(n.children)) return true;
    }
    return false;
  };

  findAndCollect(tree);
  return ids;
}
