import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.awt.event.ActionListener;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;

// 文件/目录实体
class DirItem {
    public String name;
    public boolean isFolder;
    public int size;
    public List<Integer> blockList;
    public List<DirItem> children;
    public DirItem parent;

    public DirItem(String name, boolean isFolder, DirItem parent) {
        this.name = name;
        this.isFolder = isFolder;
        this.parent = parent;
        this.size = 0;
        this.blockList = new ArrayList<>();
        this.children = new ArrayList<>();
    }
}

// 磁盘底层（简化非标准，靠目录存块列表）
class DiskSim {
    public static final int BLOCK_TOTAL = 64;
    public static final int SYS_BLOCK_NUM = 4;
    public static final int BLOCK_CAPACITY = 512;
    public int[] fatTable;
    public List<Integer> usedBlocks;
    public DirItem root;

    public DiskSim() {
        fatTable = new int[BLOCK_TOTAL];
        usedBlocks = new ArrayList<>();
        formatDisk();
    }

    public void formatDisk() {
        usedBlocks.clear();
        for (int i = 0; i < BLOCK_TOTAL; i++) {
            fatTable[i] = -1;
        }
        for (int i = 0; i < SYS_BLOCK_NUM; i++) {
            fatTable[i] = -2;
            if (!usedBlocks.contains(i)) usedBlocks.add(i);
        }
        root = new DirItem("根目录", true, null);
    }

    // 分配单个块
    public int allocSingleBlock() {
        for (int i = SYS_BLOCK_NUM; i < BLOCK_TOTAL; i++) {
            if (fatTable[i] == -1) {
                return i;
            }
        }
        return -1;
    }

    // 根据字节分配对应数量块，返回块列表
    public List<Integer> allocByByte(int byteNum) {
        List<Integer> list = new ArrayList<>();
        int count = (byteNum + BLOCK_CAPACITY - 1) / BLOCK_CAPACITY;
        for (int i = 0; i < count; i++) {
            int bid = allocSingleBlock();
            if (bid == -1) {
                // 分配失败回滚
                for (int b : list) {
                    fatTable[b] = -1;
                    usedBlocks.remove(Integer.valueOf(b));
                }
                return null;
            }
            list.add(bid);
            fatTable[bid] = -3;
            if (!usedBlocks.contains(bid)) usedBlocks.add(bid);
        }
        return list;
    }

    // 释放块列表所有块
    public void freeBlockList(List<Integer> blocks) {
        for (int b : blocks) {
            fatTable[b] = -1;
            usedBlocks.remove(Integer.valueOf(b));
        }
    }

    // 计算字节对应块数
    public int getBlockCount(int byteNum) {
        return (byteNum + BLOCK_CAPACITY - 1) / BLOCK_CAPACITY;
    }

    // ========== 磁盘统计接口 ==========
    // 总数据块（排除系统保留4块）
    public int getDataTotalBlock() {
        return BLOCK_TOTAL - SYS_BLOCK_NUM;
    }
    // 已占用数据块（剔除系统保留0-3）
    public int getDataUsedBlock() {
        int cnt = 0;
        for (int b : usedBlocks) {
            if (b >= SYS_BLOCK_NUM) cnt++;
        }
        return cnt;
    }
    // 空闲数据块
    public int getDataFreeBlock() {
        return getDataTotalBlock() - getDataUsedBlock();
    }
    // 占用百分比
    public double getUsedPercent() {
        int total = getDataTotalBlock();
        int used = getDataUsedBlock();
        if (total == 0) return 0;
        return (double) used / total * 100;
    }
}

// 主程序
public class FATSimulator {
    private DiskSim disk;
    private DirItem currentDir;
    private DirItem copyCache;

    private JTree dirTree;
    private DefaultTreeModel treeModel;
    private DefaultMutableTreeNode rootTreeNode;
    private JTable fileTable;
    private DefaultTableModel tableModel;
    private JTextArea logArea;
    private JPanel blockPanel;
    private JLabel pathLabel;
    // 新增磁盘统计标签
    private JLabel diskStatLabel;
    private JFrame frame;

    public FATSimulator() {
        disk = new DiskSim();
        currentDir = disk.root;
        copyCache = null;
        createUI();
        refreshAll();
        frame.setVisible(true);
    }

    private void createUI() {
        // 窗口标题改为：FAT模拟文件系统
        frame = new JFrame("FAT模拟文件系统");
        frame.setSize(1480, 960);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());

        // 顶部总面板：统计栏 + 按钮栏
        JPanel topAllPanel = new JPanel();
        topAllPanel.setLayout(new BorderLayout());

        // 磁盘统计行
        diskStatLabel = new JLabel();
        diskStatLabel.setFont(new Font("微软雅黑", Font.BOLD, 14));
        JPanel statPanel = new JPanel();
        statPanel.add(diskStatLabel);
        topAllPanel.add(statPanel, BorderLayout.NORTH);

        // 按钮行
        JPanel topBtnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        JButton btnUp = new JButton("↑上级目录");
        JButton btnRefresh = new JButton("刷新");
        JButton btnNewFile = new JButton("新建文件");
        JButton btnNewFolder = new JButton("新建文件夹");
        JButton btnDel = new JButton("删除");
        JButton btnRename = new JButton("重命名");
        JButton btnCopy = new JButton("复制");
        JButton btnPaste = new JButton("粘贴");
        topBtnPanel.add(btnUp);
        topBtnPanel.add(btnRefresh);
        topBtnPanel.add(btnNewFile);
        topBtnPanel.add(btnNewFolder);
        topBtnPanel.add(btnDel);
        topBtnPanel.add(btnRename);
        topBtnPanel.add(btnCopy);
        topBtnPanel.add(btnPaste);
        topAllPanel.add(topBtnPanel, BorderLayout.SOUTH);

        frame.add(topAllPanel, BorderLayout.NORTH);

        pathLabel = new JLabel("根目录/");
        JPanel pathPanel = new JPanel(new BorderLayout());
        pathPanel.add(topAllPanel, BorderLayout.NORTH);
        pathPanel.add(pathLabel, BorderLayout.WEST);

        JSplitPane splitMid = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        splitMid.setDividerLocation(280);

        rootTreeNode = new DefaultMutableTreeNode(disk.root.name);
        treeModel = new DefaultTreeModel(rootTreeNode);
        dirTree = new JTree(treeModel);
        dirTree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                DefaultMutableTreeNode node = (DefaultMutableTreeNode) dirTree.getLastSelectedPathComponent();
                if (node == null) return;
                String name = node.getUserObject().toString();
                DirItem find = searchDir(disk.root, name);
                if (find != null) {
                    currentDir = find;
                    refreshAll();
                }
            }
        });
        splitMid.setLeftComponent(new JScrollPane(dirTree));

        String[] col = {"名称", "类型", "大小(字节)", "占用块列表"};
        tableModel = new DefaultTableModel(col, 0) {
            @Override
            public boolean isCellEditable(int row, int column) {
                return false;
            }
        };
        fileTable = new JTable(tableModel);
        JPanel rightPanel = new JPanel(new BorderLayout());
        rightPanel.add(pathPanel, BorderLayout.NORTH);
        rightPanel.add(new JScrollPane(fileTable), BorderLayout.CENTER);
        splitMid.setRightComponent(rightPanel);

        JSplitPane splitBottom = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        splitBottom.setDividerLocation(680);
        logArea = new JTextArea();
        logArea.setEditable(false);
        splitBottom.setLeftComponent(new JScrollPane(logArea));

        blockPanel = new JPanel(new GridLayout(0, 8, 2, 2));
        JScrollPane blockScroll = new JScrollPane(blockPanel);
        blockScroll.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        blockScroll.setVerticalScrollBarPolicy(JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED);
        splitBottom.setRightComponent(blockScroll);

        JPanel legendPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 15, 4));
        legendPanel.setBorder(BorderFactory.createTitledBorder("磁盘色块说明（单块容量512字节）"));
        JLabel redLabel = new JLabel();
        redLabel.setOpaque(true);
        redLabel.setBackground(Color.RED);
        redLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(redLabel);
        legendPanel.add(new JLabel("系统保留块"));
        JLabel greenLabel = new JLabel();
        greenLabel.setOpaque(true);
        greenLabel.setBackground(Color.GREEN);
        greenLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(greenLabel);
        legendPanel.add(new JLabel("已占用文件数据块"));
        JLabel whiteLabel = new JLabel();
        whiteLabel.setOpaque(true);
        whiteLabel.setBackground(Color.WHITE);
        whiteLabel.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        whiteLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(whiteLabel);
        legendPanel.add(new JLabel("空闲未使用块"));

        JPanel bottomBtnPanel = new JPanel();
        JButton btnViewFAT = new JButton("查看FAT表");
        JButton btnFormat = new JButton("格式化");
        bottomBtnPanel.add(btnViewFAT);
        bottomBtnPanel.add(btnFormat);

        JPanel bottomAllPanel = new JPanel(new BorderLayout());
        bottomAllPanel.add(legendPanel, BorderLayout.NORTH);
        bottomAllPanel.add(bottomBtnPanel, BorderLayout.SOUTH);

        JPanel centerAll = new JPanel(new BorderLayout());
        centerAll.add(splitMid, BorderLayout.CENTER);
        centerAll.add(splitBottom, BorderLayout.SOUTH);

        frame.add(centerAll, BorderLayout.CENTER);
        frame.add(bottomAllPanel, BorderLayout.SOUTH);

        // 新建文件
        btnNewFile.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JPanel inputPanel = new JPanel(new GridLayout(2, 2, 8, 8));
                JTextField nameField = new JTextField();
                JTextField sizeField = new JTextField("1");
                inputPanel.add(new JLabel("文件名："));
                inputPanel.add(nameField);
                inputPanel.add(new JLabel("文件字节长度："));
                inputPanel.add(sizeField);

                int option = JOptionPane.showConfirmDialog(null, inputPanel, "新建文件", JOptionPane.OK_CANCEL_OPTION);
                if (option != JOptionPane.OK_OPTION) return;

                String fileName = nameField.getText().trim();
                String sizeText = sizeField.getText().trim();
                if (fileName.isEmpty()) {
                    JOptionPane.showMessageDialog(null, "文件名不能为空");
                    return;
                }
                if (hasSameName(currentDir, fileName)) {
                    JOptionPane.showMessageDialog(null, "同目录存在同名项目");
                    return;
                }
                int fileSize;
                try {
                    fileSize = Integer.parseInt(sizeText);
                    if (fileSize <= 0) return;
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(null, "请输入有效数字");
                    return;
                }
                int blockCnt = disk.getBlockCount(fileSize);
                List<Integer> blocks = disk.allocByByte(fileSize);
                if (blocks == null) {
                    logPrint("磁盘空间不足，需要" + blockCnt + "块");
                    return;
                }
                DirItem newFile = new DirItem(fileName, false, currentDir);
                newFile.size = fileSize;
                newFile.blockList = blocks;
                currentDir.children.add(newFile);
                logPrint("文件[" + fileName + "] 创建 | 字节：" + fileSize + " | 占用块：" + blocks);
                refreshAll();
            }
        });

        // 新建文件夹
        btnNewFolder.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                String name = JOptionPane.showInputDialog("输入文件夹名");
                if (name == null || name.trim().isEmpty()) return;
                String n = name.trim();
                if (hasSameName(currentDir, n)) {
                    JOptionPane.showMessageDialog(null, "同名项目已存在");
                    return;
                }
                DirItem folder = new DirItem(n, true, currentDir);
                currentDir.children.add(folder);
                logPrint("文件夹 " + n + " 创建成功");
                refreshAll();
            }
        });

        // 删除按钮
        btnDel.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                deleteItem();
            }
        });

        // 重命名
        btnRename.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                renameItem();
            }
        });

        // 复制
        btnCopy.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                copyItem();
            }
        });

        // 粘贴
        btnPaste.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (copyCache == null) {
                    logPrint("先复制文件/文件夹");
                    return;
                }
                String pasteName = copyCache.name;
                if (hasSameName(currentDir, pasteName)) {
                    JOptionPane.showMessageDialog(null, "同名项目已存在");
                    return;
                }
                if (copyCache.isFolder) {
                    DirItem newFolder = new DirItem(pasteName, true, currentDir);
                    currentDir.children.add(newFolder);
                    logPrint("粘贴文件夹成功");
                } else {
                    int byteS = copyCache.size;
                    List<Integer> newBlocks = disk.allocByByte(byteS);
                    if (newBlocks == null) {
                        logPrint("磁盘空间不足");
                        return;
                    }
                    DirItem newFile = new DirItem(pasteName, false, currentDir);
                    newFile.size = byteS;
                    newFile.blockList = newBlocks;
                    currentDir.children.add(newFile);
                    logPrint("粘贴文件成功，占用块：" + newBlocks);
                }
                refreshAll();
            }
        });

        // 格式化
        btnFormat.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                int opt = JOptionPane.showConfirmDialog(null, "确认清空所有数据？");
                if (opt == JOptionPane.YES_OPTION) {
                    disk.formatDisk();
                    currentDir = disk.root;
                    copyCache = null;
                    logPrint("磁盘格式化完成");
                    refreshAll();
                }
            }
        });

        // 查看FAT表
        btnViewFAT.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                StringBuilder sb = new StringBuilder("FAT说明：-2保留 -1空闲 -3占用\n");
                for (int i = 0; i < DiskSim.BLOCK_TOTAL; i++) {
                    sb.append("块").append(i).append(" = ").append(disk.fatTable[i]).append("\n");
                }
                JTextArea ta = new JTextArea(sb.toString(),20,25);
                ta.setEditable(false);
                JOptionPane.showMessageDialog(null, new JScrollPane(ta));
            }
        });

        // 返回上级
        btnUp.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                if (currentDir.parent != null) {
                    currentDir = currentDir.parent;
                    refreshAll();
                } else {
                    logPrint("已到根目录");
                }
            }
        });

        btnRefresh.addActionListener(new ActionListener() {
            @Override
            public void actionPerformed(ActionEvent e) {
                refreshAll();
            }
        });
    }

    // 更新磁盘统计文本
    private void refreshDiskStat() {
        int total = disk.getDataTotalBlock();
        int used = disk.getDataUsedBlock();
        int free = disk.getDataFreeBlock();
        double rate = disk.getUsedPercent();
        String statText = String.format(
                "【磁盘统计】总数据块：%d ｜ 已占用：%d ｜ 空闲块：%d ｜ 磁盘占用率：%.2f%%",
                total, used, free, rate
        );
        diskStatLabel.setText(statText);
    }

    // 递归释放文件夹内所有文件块
    private void recursiveFree(DirItem item) {
        if (!item.isFolder) {
            disk.freeBlockList(item.blockList);
            logPrint("释放文件[" + item.name + "] 所有磁盘块");
            return;
        }
        for (DirItem child : item.children) {
            recursiveFree(child);
        }
    }

    // 判断同目录重名
    private boolean hasSameName(DirItem parent, String target) {
        for (DirItem c : parent.children) {
            if (c.name.equals(target)) return true;
        }
        return false;
    }

    private void logPrint(String text) {
        logArea.append(text + "\n");
        logArea.setCaretPosition(logArea.getDocument().getLength());
    }

    // 递归查找目录
    private DirItem searchDir(DirItem root, String target) {
        if (root.name.equals(target)) return root;
        for (DirItem c : root.children) {
            DirItem res = searchDir(c, target);
            if (res != null) return res;
        }
        return null;
    }

    private void refreshAll() {
        refreshDiskStat();  // 刷新磁盘统计
        refreshPathText();
        refreshTable();
        refreshBlockPanel();
        refreshTree();
    }

    private void refreshPathText() {
        List<String> list = new ArrayList<>();
        DirItem temp = currentDir;
        while (temp != null) {
            list.add(0, temp.name);
            temp = temp.parent;
        }
        StringBuilder sb = new StringBuilder("当前目录：");
        for (String s : list) sb.append(s).append("/");
        pathLabel.setText(sb.toString());
    }

    // 刷新文件表格
    private void refreshTable() {
        tableModel.setRowCount(0);
        for (DirItem item : currentDir.children) {
            String type = item.isFolder ? "文件夹" : "文件";
            String blockInfo = item.isFolder ? "无" : item.blockList.toString();
            tableModel.addRow(new Object[]{item.name, type, item.size, blockInfo});
        }
    }

    // 刷新磁盘色块
    private void refreshBlockPanel() {
        blockPanel.removeAll();
        Dimension blockSize = new Dimension(38, 38);
        for (int i = 0; i < DiskSim.BLOCK_TOTAL; i++) {
            JLabel label = new JLabel(String.valueOf(i), SwingConstants.CENTER);
            label.setPreferredSize(blockSize);
            label.setBorder(BorderFactory.createLineBorder(Color.GRAY));
            label.setOpaque(true);
            if (disk.usedBlocks.contains(i)) {
                if (i < DiskSim.SYS_BLOCK_NUM) {
                    label.setBackground(Color.RED);
                } else {
                    label.setBackground(Color.GREEN);
                }
            } else {
                label.setBackground(Color.WHITE);
            }
            blockPanel.add(label);
        }
        blockPanel.revalidate();
        blockPanel.repaint();
    }

    // 刷新目录树
    private void refreshTree() {
        rootTreeNode.removeAllChildren();
        buildTree(rootTreeNode, disk.root);
        treeModel.reload();
    }

    private void buildTree(DefaultMutableTreeNode node, DirItem dir) {
        for (DirItem c : dir.children) {
            DefaultMutableTreeNode childNode = new DefaultMutableTreeNode(c.name);
            node.add(childNode);
            if (c.isFolder) buildTree(childNode, c);
        }
    }

    // 获取表格选中项
    private DirItem getSelectedItem() {
        int row = fileTable.getSelectedRow();
        if (row == -1) return null;
        String name = tableModel.getValueAt(row, 0).toString();
        for (DirItem item : currentDir.children) {
            if (item.name.equals(name)) return item;
        }
        return null;
    }

    // 删除逻辑
    private void deleteItem() {
        DirItem target = getSelectedItem();
        if (target == null) {
            logPrint("请先选中文件/文件夹");
            return;
        }
        int opt = JOptionPane.showConfirmDialog(null, "确认删除 " + target.name + "，内部文件全部释放");
        if (opt != JOptionPane.YES_OPTION) return;
        recursiveFree(target);
        currentDir.children.remove(target);
        logPrint("已删除 " + target.name);
        refreshAll();
    }

    // 重命名
    private void renameItem() {
        DirItem target = getSelectedItem();
        if (target == null) return;
        String newName = JOptionPane.showInputDialog("输入新名称", target.name);
        if (newName == null || newName.trim().isEmpty()) return;
        String real = newName.trim();
        if (real.equals(target.name)) return;
        if (hasSameName(currentDir, real)) {
            JOptionPane.showMessageDialog(null, "同名项目存在");
            return;
        }
        target.name = real;
        logPrint("重命名完成：" + real);
        refreshAll();
    }

    // 复制缓存
    private void copyItem() {
        DirItem target = getSelectedItem();
        if (target == null) {
            logPrint("选中文件/文件夹");
            return;
        }
        copyCache = target;
        logPrint("已复制：" + target.name);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new FATSimulator());
    }
}