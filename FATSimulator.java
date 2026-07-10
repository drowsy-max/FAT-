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
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * FCB文件控制块，真实标准32字节目录项结构
 * 每条FCB固定占用32字节，持久化写入磁盘目录块
 */
class FCB {
    // 0~10字节 文件名
    public String fileName;
    // 11字节 文件属性 0=文件 1=文件夹
    public int attr;
    // 26~27字节 起始块号（文件首块）
    public int startBlock;
    // 28~31字节 文件大小
    public int fileSize;
    // 父目录块号：该FCB存储在哪一块
    public int dirBlock;

    public FCB(String name, int attr, int startBlk, int size, int dirBlk) {
        this.fileName = name;
        this.attr = attr;
        this.startBlock = startBlk;
        this.fileSize = size;
        this.dirBlock = dirBlk;
    }
}

/**
 * 目录/文件内存逻辑节点，上层交互使用
 * 真实元数据持久化依靠FCB写入磁盘
 */
class DirItem {
    public String name;
    public boolean isFolder;
    public int size;
    public int firstBlock;
    // 存放自身FCB的磁盘块号
    public int fcbBlock;
    // 文件夹自身存储子FCB的磁盘块
    public int dirDataBlock;
    public List<DirItem> children;
    public DirItem parent;

    public DirItem(String name, boolean isFolder, DirItem parent) {
        this.name = name;
        this.isFolder = isFolder;
        this.parent = parent;
        this.size = 0;
        this.firstBlock = -1;
        this.fcbBlock = -1;
        this.dirDataBlock = -1;
        this.children = new ArrayList<>();
    }
}

/**
 * 磁盘底层模拟模块（完整物理布局+持久化FAT/FCB/文件数据）
 * 物理布局划分：
 * 块0：引导扇区BPB
 * 块1：主FAT表
 * 块2：FAT备份表
 * 块3：根目录区（存放根FCB）
 * 块4~63：用户数据块（文件内容/子目录FCB）
 * 单块容量512字节，一条FCB占32字节，一块最多存16条FCB
 */
class DiskSim {
    // 磁盘基础常量
    public static final int BLOCK_TOTAL = 64;
    public static final int SYS_BLOCK_NUM = 4;
    public static final int BLOCK_CAPACITY = 512;
    // 每条FCB目录项固定32字节
    public static final int FCB_SIZE = 32;
    // 一块最多存储FCB数量
    public static final int FCB_PER_BLOCK = BLOCK_CAPACITY / FCB_SIZE;

    // 磁盘物理缓冲区：模拟64个512字节磁盘块
    public byte[][] diskBuffer;
    // 内存FAT数组，同步写入块1、块2
    public int[] fatTable;
    public Set<Integer> usedBlocks;
    public List<Integer> allUsedBlockList;
    public DirItem root;

    public DiskSim() {
        diskBuffer = new byte[BLOCK_TOTAL][BLOCK_CAPACITY];
        fatTable = new int[BLOCK_TOTAL];
        usedBlocks = new HashSet<>();
        allUsedBlockList = new ArrayList<>();
        formatDisk();
    }

    /**
     * 格式化磁盘，重置所有物理块、FAT、根目录FCB
     */
    public void formatDisk() {
        usedBlocks.clear();
        allUsedBlockList.clear();
        // 清空所有磁盘缓冲区
        for (int i = 0; i < BLOCK_TOTAL; i++) {
            diskBuffer[i] = new byte[BLOCK_CAPACITY];
            fatTable[i] = -1;
        }
        // 系统保留块标记 -2
        for (int i = 0; i < SYS_BLOCK_NUM; i++) {
            fatTable[i] = -2;
            usedBlocks.add(i);
            if (!allUsedBlockList.contains(i)) allUsedBlockList.add(i);
        }
        // 初始化引导扇区 块0 BPB参数写入缓冲区
        writeBPBBlock(0);
        // 将初始空FAT同步写入块1主FAT、块2备份FAT
        syncFatToDisk();
        // 创建根目录，根FCB存储在块3
        root = new DirItem("根目录", true, null);
        root.fcbBlock = 3;
        root.dirDataBlock = -1;
    }

    /**
     * 块0写入BPB引导扇区磁盘参数
     */
    private void writeBPBBlock(int blk) {
        byte[] buf = diskBuffer[blk];
        // 偏移0：总块数
        int pos = 0;
        writeIntToBuf(buf, pos, BLOCK_TOTAL);
        pos += 4;
        // 偏移4：单块大小
        writeIntToBuf(buf, pos, BLOCK_CAPACITY);
        pos += 4;
        // 偏移8：系统保留块数量
        writeIntToBuf(buf, pos, SYS_BLOCK_NUM);
    }

    /**
     * 将内存fatTable同步写入块1(主FAT)、块2(备份FAT)
     */
    public void syncFatToDisk() {
        byte[] mainFatBuf = diskBuffer[1];
        byte[] bakFatBuf = diskBuffer[2];
        int pos = 0;
        for (int val : fatTable) {
            writeIntToBuf(mainFatBuf, pos, val);
            writeIntToBuf(bakFatBuf, pos, val);
            pos += 4;
        }
    }

    /**
     * 向磁盘指定块偏移写入int数值
     */
    private void writeIntToBuf(byte[] buf, int offset, int num) {
        buf[offset] = (byte) (num & 0xFF);
        buf[offset+1] = (byte) ((num >> 8) & 0xFF);
        buf[offset+2] = (byte) ((num >> 16) & 0xFF);
        buf[offset+3] = (byte) ((num >> 24) & 0xFF);
    }

    /**
     * 分配单个空闲数据块，4号起跳过系统块
     */
    public int allocSingleBlock() {
        for (int i = SYS_BLOCK_NUM; i < BLOCK_TOTAL; i++) {
            if (fatTable[i] == -1) {
                fatTable[i] = -4;
                usedBlocks.add(i);
                if (!allUsedBlockList.contains(i)) allUsedBlockList.add(i);
                syncFatToDisk();
                return i;
            }
        }
        return -1;
    }

    /**
     * 分配文件完整FAT链表，同步更新磁盘FAT块
     */
    public int allocFileChain(int byteNum) {
        int blockCount = (byteNum + BLOCK_CAPACITY - 1) / BLOCK_CAPACITY;
        List<Integer> tempBlocks = new ArrayList<>();

        for (int i = 0; i < blockCount; i++) {
            int bid = allocSingleBlock();
            if (bid == -1) {
                for (int b : tempBlocks) {
                    fatTable[b] = -1;
                    usedBlocks.remove(b);
                    allUsedBlockList.remove(Integer.valueOf(b));
                }
                syncFatToDisk();
                return -1;
            }
            tempBlocks.add(bid);
        }

        for (int i = 0; i < tempBlocks.size() - 1; i++) {
            int curr = tempBlocks.get(i);
            int next = tempBlocks.get(i+1);
            fatTable[curr] = next;
        }
        int last = tempBlocks.get(tempBlocks.size()-1);
        fatTable[last] = -4;
        syncFatToDisk();
        return tempBlocks.get(0);
    }

    /**
     * 释放整条文件FAT链表，同步更新磁盘FAT
     */
    public void freeFileChain(int startBlock) {
        int curr = startBlock;
        while (curr != -4 && curr != -1) {
            int next = fatTable[curr];
            fatTable[curr] = -1;
            usedBlocks.remove(curr);
            allUsedBlockList.remove(Integer.valueOf(curr));
            curr = next;
        }
        syncFatToDisk();
    }

    /**
     * 在指定目录块写入FCB目录项（持久化）
     */
    public void writeFCBToBlock(int blk, FCB fcb) {
        byte[] buf = diskBuffer[blk];
        int emptyOff = findEmptyFCBOffset(blk);
        // 写入文件名
        byte[] nameBytes = fcb.fileName.getBytes();
        System.arraycopy(nameBytes, 0, buf, emptyOff, Math.min(11, nameBytes.length));
        // 属性
        buf[emptyOff + 11] = (byte) fcb.attr;
        // 起始块
        writeIntToBuf(buf, emptyOff + 26, fcb.startBlock);
        // 文件大小
        writeIntToBuf(buf, emptyOff + 28, fcb.fileSize);
    }

    /**
     * 查找块内空白FCB偏移位置
     */
    private int findEmptyFCBOffset(int blk) {
        byte[] buf = diskBuffer[blk];
        for (int i = 0; i < FCB_PER_BLOCK; i++) {
            int off = i * FCB_SIZE;
            if (buf[off] == 0) return off;
        }
        return -1;
    }

    public int getBlockCount(int byteNum) {
        return (byteNum + BLOCK_CAPACITY - 1) / BLOCK_CAPACITY;
    }

    public int getDataTotalBlock() {
        return BLOCK_TOTAL - SYS_BLOCK_NUM;
    }
    public int getDataUsedBlock() {
        int cnt = 0;
        for (int b : usedBlocks) if (b >= SYS_BLOCK_NUM) cnt++;
        return cnt;
    }
    public int getDataFreeBlock() {
        return getDataTotalBlock() - getDataUsedBlock();
    }
    public double getUsedPercent() {
        int total = getDataTotalBlock();
        if (total == 0) return 0;
        return (double) getDataUsedBlock() / total * 100;
    }
}

/**
 * 程序主界面类（补齐目录磁盘块、FCB持久化、FAT持久化、块查看按钮）
 */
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
        frame = new JFrame("完整FAT文件系统模拟器（含FCB/磁盘分区/持久化FAT）");
        frame.setSize(1520, 1000);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());

        JPanel topAllPanel = new JPanel();
        topAllPanel.setLayout(new BorderLayout());
        diskStatLabel = new JLabel();
        diskStatLabel.setFont(new Font("微软雅黑", Font.BOLD, 14));
        JPanel statPanel = new JPanel();
        statPanel.add(diskStatLabel);
        topAllPanel.add(statPanel, BorderLayout.NORTH);

        JPanel topBtnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 5));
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

        String[] col = {"名称", "类型", "大小(字节)", "首块", "FCB存储块", "目录存储块"};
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
        splitBottom.setRightComponent(blockScroll);

        JPanel legendPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 12, 4));
        legendPanel.setBorder(BorderFactory.createTitledBorder("磁盘色块：块0=引导｜块1=主FAT｜块2=备份FAT｜块3=根目录FCB区"));
        JLabel redLabel = new JLabel();
        redLabel.setOpaque(true);
        redLabel.setBackground(Color.RED);
        redLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(redLabel);
        legendPanel.add(new JLabel("系统保留(0-3)"));
        JLabel greenLabel = new JLabel();
        greenLabel.setOpaque(true);
        greenLabel.setBackground(Color.GREEN);
        greenLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(greenLabel);
        legendPanel.add(new JLabel("数据占用块"));
        JLabel whiteLabel = new JLabel();
        whiteLabel.setOpaque(true);
        whiteLabel.setBackground(Color.WHITE);
        whiteLabel.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        whiteLabel.setPreferredSize(new Dimension(20, 20));
        legendPanel.add(whiteLabel);
        legendPanel.add(new JLabel("空闲块"));

        JPanel bottomBtnPanel = new JPanel();
        JButton btnViewFAT = new JButton("查看完整FAT链表");
        JButton btnViewBlock = new JButton("查看磁盘块内容");
        JButton btnFormat = new JButton("格式化磁盘");
        bottomBtnPanel.add(btnViewFAT);
        bottomBtnPanel.add(btnViewBlock);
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
        btnNewFile.addActionListener(e -> {
            JPanel inputPanel = new JPanel(new GridLayout(2, 2, 8, 8));
            JTextField nameField = new JTextField();
            JTextField sizeField = new JTextField("1");
            inputPanel.add(new JLabel("文件名："));
            inputPanel.add(nameField);
            inputPanel.add(new JLabel("文件字节："));
            inputPanel.add(sizeField);
            int opt = JOptionPane.showConfirmDialog(null, inputPanel, "新建文件", JOptionPane.OK_CANCEL_OPTION);
            if (opt != JOptionPane.OK_OPTION) return;
            String fn = nameField.getText().trim();
            String szTxt = sizeField.getText().trim();
            if (fn.isEmpty()) {
                JOptionPane.showMessageDialog(null, "文件名不能为空");
                return;
            }
            if (hasSameName(currentDir, fn)) {
                JOptionPane.showMessageDialog(null, "同名已存在");
                return;
            }
            int sz;
            try {
                sz = Integer.parseInt(szTxt);
                if (sz <= 0) return;
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(null, "数字非法");
                return;
            }
            int blkCnt = disk.getBlockCount(sz);
            int firstBlk = disk.allocFileChain(sz);
            if (firstBlk == -1) {
                logPrint("磁盘不足，需要" + blkCnt + "块");
                return;
            }
            // 获取当前目录存储FCB的磁盘块
            int fcbBlk = currentDir.isFolder ? currentDir.dirDataBlock : 3;
            if (fcbBlk == -1) fcbBlk = 3;
            // 持久化FCB到磁盘
            FCB newFcb = new FCB(fn, 0, firstBlk, sz, fcbBlk);
            disk.writeFCBToBlock(fcbBlk, newFcb);
            // 内存节点
            DirItem newFile = new DirItem(fn, false, currentDir);
            newFile.size = sz;
            newFile.firstBlock = firstBlk;
            newFile.fcbBlock = fcbBlk;
            currentDir.children.add(newFile);
            logPrint("文件[" + fn + "]创建，FCB写入块" + fcbBlk + "，首块" + firstBlk);
            refreshAll();
        });

        // 新建文件夹
        btnNewFolder.addActionListener(e -> {
            String name = JOptionPane.showInputDialog("输入文件夹名");
            if (name == null || name.trim().isEmpty()) return;
            String n = name.trim();
            if (hasSameName(currentDir, n)) {
                JOptionPane.showMessageDialog(null, "同名已存在");
                return;
            }
            // 分配磁盘块存放该文件夹子FCB
            int dirBlk = disk.allocSingleBlock();
            if (dirBlk == -1) {
                logPrint("无空闲块存放目录FCB");
                return;
            }
            int fcbStoreBlk = currentDir.dirDataBlock == -1 ? 3 : currentDir.dirDataBlock;
            FCB fcb = new FCB(n, 1, dirBlk, 0, fcbStoreBlk);
            disk.writeFCBToBlock(fcbStoreBlk, fcb);
            DirItem folder = new DirItem(n, true, currentDir);
            folder.fcbBlock = fcbStoreBlk;
            folder.dirDataBlock = dirBlk;
            currentDir.children.add(folder);
            logPrint("文件夹[" + n + "]创建，目录FCB存储块：" + dirBlk);
            refreshAll();
        });

        btnDel.addActionListener(e -> deleteItem());
        btnRename.addActionListener(e -> renameItem());
        btnCopy.addActionListener(e -> copyItem());
        btnPaste.addActionListener(e -> pasteItem());

        // 格式化
        btnFormat.addActionListener(e -> {
            int opt = JOptionPane.showConfirmDialog(null, "格式化将清空所有FAT/FCB/文件数据！");
            if (opt == JOptionPane.YES_OPTION) {
                disk.formatDisk();
                currentDir = disk.root;
                copyCache = null;
                logPrint("磁盘格式化完成，FAT同步至块1、2，根FCB存于块3");
                refreshAll();
            }
        });

        // 查看FAT
        btnViewFAT.addActionListener(e -> {
            StringBuilder sb = new StringBuilder("FAT说明：-2系统 -1空闲 -4尾 数字=下一块\n主FAT(块1)、备份FAT(块2)同步更新\n");
            for (int i = 0; i < DiskSim.BLOCK_TOTAL; i++) {
                sb.append(String.format("块%02d → %d\n", i, disk.fatTable[i]));
            }
            JTextArea ta = new JTextArea(sb.toString());
            ta.setEditable(false);
            JOptionPane.showMessageDialog(null, new JScrollPane(ta), "FAT完整表", JOptionPane.PLAIN_MESSAGE);
        });

        // 查看磁盘块缓冲区
        btnViewBlock.addActionListener(e -> {
            String input = JOptionPane.showInputDialog("输入要查看的块号(0~63)");
            if (input == null) return;
            int blk;
            try {
                blk = Integer.parseInt(input);
                if (blk < 0 || blk >= DiskSim.BLOCK_TOTAL) return;
            } catch (Exception ex) {
                return;
            }
            StringBuilder sb = new StringBuilder("块" + blk + " 原始字节数据\n");
            byte[] buf = disk.diskBuffer[blk];
            for (int i = 0; i < buf.length; i++) {
                sb.append(String.format("%02X ", buf[i] & 0xFF));
                if ((i+1) % 32 == 0) sb.append("\n");
            }
            JTextArea ta = new JTextArea(sb.toString(), 30, 40);
            ta.setEditable(false);
            JOptionPane.showMessageDialog(null, new JScrollPane(ta), "块" + blk + "缓冲区", JOptionPane.PLAIN_MESSAGE);
        });

        btnUp.addActionListener(e -> {
            if (currentDir.parent != null) {
                currentDir = currentDir.parent;
                refreshAll();
            } else logPrint("已是根目录");
        });
        btnRefresh.addActionListener(e -> refreshAll());
    }

    private void pasteItem() {
        if (copyCache == null) {
            logPrint("请先复制");
            return;
        }
        String base = copyCache.name;
        String real = base;
        int num = 1;
        while (hasSameName(currentDir, real)) {
            real = base + "_副本" + num++;
        }
        if (copyCache.isFolder) {
            int newDirBlk = disk.allocSingleBlock();
            DirItem newFolder = new DirItem(real, true, currentDir);
            newFolder.dirDataBlock = newDirBlk;
            newFolder.fcbBlock = currentDir.dirDataBlock == -1 ? 3 : currentDir.dirDataBlock;
            currentDir.children.add(newFolder);
            copyFolderRecursive(copyCache, newFolder);
            logPrint("粘贴文件夹[" + real + "]，目录块：" + newDirBlk);
        } else {
            int sz = copyCache.size;
            int newFirst = disk.allocFileChain(sz);
            if (newFirst == -1) {
                logPrint("空间不足粘贴失败");
                return;
            }
            int fcbBlk = currentDir.dirDataBlock == -1 ? 3 : currentDir.dirDataBlock;
            disk.writeFCBToBlock(fcbBlk, new FCB(real, 0, newFirst, sz, fcbBlk));
            DirItem newFile = new DirItem(real, false, currentDir);
            newFile.size = sz;
            newFile.firstBlock = newFirst;
            newFile.fcbBlock = fcbBlk;
            currentDir.children.add(newFile);
            logPrint("粘贴文件[" + real + "]，FCB块" + fcbBlk);
        }
        refreshAll();
    }

    private void copyFolderRecursive(DirItem src, DirItem dest) {
        for (DirItem child : src.children) {
            if (child.isFolder) {
                int blk = disk.allocSingleBlock();
                DirItem sub = new DirItem(child.name, true, dest);
                sub.dirDataBlock = blk;
                sub.fcbBlock = dest.dirDataBlock;
                dest.children.add(sub);
                disk.writeFCBToBlock(dest.dirDataBlock, new FCB(child.name, 1, blk, 0, dest.dirDataBlock));
                copyFolderRecursive(child, sub);
            } else {
                int sz = child.size;
                int newFirst = disk.allocFileChain(sz);
                disk.writeFCBToBlock(dest.dirDataBlock, new FCB(child.name, 0, newFirst, sz, dest.dirDataBlock));
                DirItem subFile = new DirItem(child.name, false, dest);
                subFile.size = sz;
                subFile.firstBlock = newFirst;
                subFile.fcbBlock = dest.dirDataBlock;
                dest.children.add(subFile);
            }
        }
    }

    private void refreshDiskStat() {
        int total = disk.getDataTotalBlock();
        int used = disk.getDataUsedBlock();
        int free = disk.getDataFreeBlock();
        double rate = disk.getUsedPercent();
        diskStatLabel.setText(String.format("总数据块：%d 已占用：%d 空闲：%d 占用率：%.2f%%", total, used, free, rate));
    }

    private void recursiveFree(DirItem item) {
        if (!item.isFolder) {
            disk.freeFileChain(item.firstBlock);
            logPrint("释放文件[" + item.name + "]FAT链表");
            return;
        }
        List<DirItem> temp = new ArrayList<>(item.children);
        for (DirItem c : temp) recursiveFree(c);
        // 释放文件夹自身存储FCB的数据块
        if (item.dirDataBlock != -1) {
            disk.freeFileChain(item.dirDataBlock);
        }
    }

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

    private DirItem searchDir(DirItem root, String target) {
        if (root.name.equals(target)) return root;
        for (DirItem c : root.children) {
            DirItem res = searchDir(c, target);
            if (res != null) return res;
        }
        return null;
    }

    private void refreshAll() {
        refreshDiskStat();
        refreshPathText();
        refreshTable();
        refreshBlockPanel();
        refreshTree();
    }

    private void refreshPathText() {
        List<String> list = new ArrayList<>();
        DirItem tmp = currentDir;
        while (tmp != null) {
            list.add(0, tmp.name);
            tmp = tmp.parent;
        }
        StringBuilder sb = new StringBuilder("当前目录：");
        list.forEach(s -> sb.append(s).append("/"));
        pathLabel.setText(sb.toString());
    }

    private void refreshTable() {
        tableModel.setRowCount(0);
        for (DirItem item : currentDir.children) {
            String type = item.isFolder ? "文件夹" : "文件";
            String firstBlk = item.isFolder ? "无" : String.valueOf(item.firstBlock);
            String fcbBlk = String.valueOf(item.fcbBlock);
            String dirBlk = item.dirDataBlock == -1 ? "无" : String.valueOf(item.dirDataBlock);
            tableModel.addRow(new Object[]{item.name, type, item.size, firstBlk, fcbBlk, dirBlk});
        }
    }

    private void refreshBlockPanel() {
        blockPanel.removeAll();
        Dimension size = new Dimension(38, 38);
        for (int i = 0; i < DiskSim.BLOCK_TOTAL; i++) {
            JLabel lbl = new JLabel(String.valueOf(i), SwingConstants.CENTER);
            lbl.setPreferredSize(size);
            lbl.setBorder(BorderFactory.createLineBorder(Color.GRAY));
            lbl.setOpaque(true);
            if (disk.allUsedBlockList.contains(i)) {
                if (i < DiskSim.SYS_BLOCK_NUM) lbl.setBackground(Color.RED);
                else lbl.setBackground(Color.GREEN);
            } else lbl.setBackground(Color.WHITE);
            blockPanel.add(lbl);
        }
        blockPanel.revalidate();
        blockPanel.repaint();
    }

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

    private DirItem getSelectedItem() {
        int row = fileTable.getSelectedRow();
        if (row == -1) return null;
        String name = tableModel.getValueAt(row, 0).toString();
        for (DirItem item : currentDir.children) {
            if (item.name.equals(name)) return item;
        }
        return null;
    }

    private void deleteItem() {
        DirItem target = getSelectedItem();
        if (target == null) {
            logPrint("请选中条目");
            return;
        }
        int opt = JOptionPane.showConfirmDialog(null, "删除将释放文件FAT与目录FCB存储块");
        if (opt != JOptionPane.YES_OPTION) return;
        recursiveFree(target);
        currentDir.children.remove(target);
        logPrint("已删除 " + target.name);
        refreshAll();
    }

    private void renameItem() {
        DirItem target = getSelectedItem();
        if (target == null) return;
        String newName = JOptionPane.showInputDialog("输入新名称", target.name);
        if (newName == null || newName.trim().isEmpty()) return;
        String real = newName.trim();
        if (real.equals(target.name)) return;
        if (hasSameName(currentDir, real)) {
            JOptionPane.showMessageDialog(null, "重名");
            return;
        }
        target.name = real;
        logPrint("重命名为：" + real);
        refreshAll();
    }

    private void copyItem() {
        DirItem target = getSelectedItem();
        if (target == null) {
            logPrint("请选中条目");
            return;
        }
        copyCache = target;
        logPrint("已复制：" + target.name);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(FATSimulator::new);
    }
}