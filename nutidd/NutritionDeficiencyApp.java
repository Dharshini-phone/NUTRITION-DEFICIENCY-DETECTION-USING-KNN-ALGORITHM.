/*
 NutritionDeficiencyApp.java
 Single-file Java Swing application (merged with a simple detector dialog).
 Compile: javac NutritionDeficiencyApp.java
 Run:     java NutritionDeficiencyApp
*/

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.imageio.ImageIO;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.print.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class NutritionDeficiencyApp extends JFrame {

    // UI components
    private JLabel imageLabel;
    private JTextArea resultArea;
    private JButton uploadBtn, analyzeBtn, reportBtn, saveHtmlBtn, printBtn, adminBtn, chartBtn, simpleDetectorBtn;
    private BufferedImage uploadedImage;
    private BufferedImage skinOnlyImage; // skin crop preview
    private Color dominantColor;
    private final File historyFile = new File("history.csv");

    public NutritionDeficiencyApp() {
        setTitle("Nutrition Deficiency Detector — Advanced Skin");
        setSize(980, 760);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLayout(new BorderLayout());

        // Top panel with buttons
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 8));
        uploadBtn = new JButton("Upload Image");
        analyzeBtn = new JButton("Analyze Image (Skin-based)");
        analyzeBtn.setEnabled(false);
        reportBtn = new JButton("Generate Report (TXT)");
        saveHtmlBtn = new JButton("Generate HTML Report");
        printBtn = new JButton("Print / Save as PDF");
        adminBtn = new JButton("Admin Login");
        chartBtn = new JButton("Show Chart");
        simpleDetectorBtn = new JButton("Open Simple Detector");

        top.add(uploadBtn);
        top.add(analyzeBtn);
        top.add(reportBtn);
        top.add(saveHtmlBtn);
        top.add(printBtn);
        top.add(simpleDetectorBtn);
        top.add(adminBtn);
        top.add(chartBtn);

        add(top, BorderLayout.NORTH);

        // Center split: image left, results right
        JSplitPane centerSplit = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        centerSplit.setResizeWeight(0.50);

        // Image panel
        JPanel leftPanel = new JPanel(new BorderLayout());
        imageLabel = new JLabel("No Image Selected", SwingConstants.CENTER);
        imageLabel.setPreferredSize(new Dimension(480, 560));
        imageLabel.setBorder(new javax.swing.border.LineBorder(Color.GRAY));
        leftPanel.add(imageLabel, BorderLayout.CENTER);

        // Right panel
        JPanel rightPanel = new JPanel(new BorderLayout());
        resultArea = new JTextArea();
        resultArea.setEditable(false);
        resultArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        resultArea.setBorder(new EmptyBorder(10, 10, 10, 10));
        rightPanel.add(new JScrollPane(resultArea), BorderLayout.CENTER);

        centerSplit.setLeftComponent(leftPanel);
        centerSplit.setRightComponent(rightPanel);
        add(centerSplit, BorderLayout.CENTER);

        // Bottom status
        JLabel status = new JLabel("Ready");
        add(status, BorderLayout.SOUTH);

        // Button actions
        uploadBtn.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            int res = fc.showOpenDialog(this);
            if (res == JFileChooser.APPROVE_OPTION) {
                try {
                    File f = fc.getSelectedFile();
                    uploadedImage = ImageIO.read(f);
                    Image scaled = uploadedImage.getScaledInstance(480, 480, Image.SCALE_SMOOTH);
                    imageLabel.setIcon(new ImageIcon(scaled));
                    imageLabel.setText(null);
                    analyzeBtn.setEnabled(true);
                    resultArea.setText("Image loaded: " + f.getName() + "\nClick 'Analyze Image (Skin-based)' to proceed.\n");
                    status.setText("Image loaded: " + f.getName());
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(this, "Unable to load image: " + ex.getMessage());
                    status.setText("Error loading image");
                }
            }
        });

        analyzeBtn.addActionListener(e -> {
            if (uploadedImage == null) {
                JOptionPane.showMessageDialog(this, "Upload an image first.");
                return;
            }
            status.setText("Analyzing (Skin detection + Blob extraction)...");
            resultArea.setText("Analyzing image — extracting skin pixels and largest skin blob, running KMeans and analysis...\n");
            // run analysis in background to keep UI responsive
            new Thread(() -> {
                try {
                    // 1) Build combined skin mask using YCbCr + HSV
                    boolean[][] skinMask = buildSkinMask(uploadedImage);
                    // 2) Clean mask (morphological open/close)
                    skinMask = morphClean(skinMask, 3, 3);
                    // 3) Find largest connected component (largest skin blob)
                    Rect bbox = findLargestBlobBoundingBox(skinMask);
                    if (bbox == null) {
                        SwingUtilities.invokeLater(() -> resultArea.append("No significant skin region detected. Trying broader mask...\n"));
                        boolean[][] relaxed = buildSkinMaskRelaxed(uploadedImage);
                        relaxed = morphClean(relaxed, 3, 3);
                        bbox = findLargestBlobBoundingBox(relaxed);
                        if (bbox == null) {
                            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "No skin region detected. Try a clearer photo with face visible."));
                            return;
                        } else {
                            skinMask = relaxed;
                        }
                    }
                    // 4) Crop to bounding box and create masked skin image
                    skinOnlyImage = createMaskedCrop(uploadedImage, skinMask, bbox);
                    if (skinOnlyImage == null) {
                        SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "Failed to create skin crop."));
                        return;
                    }
                    // show skin-only preview (scaled)
                    Image prev = skinOnlyImage.getScaledInstance(320, 320, Image.SCALE_SMOOTH);
                    SwingUtilities.invokeLater(() -> imageLabel.setIcon(new ImageIcon(prev)));

                    // 5) Run KMeans on skinOnly to get dominant color
                    dominantColor = getDominantColorKMeans(skinOnlyImage, 3);

                    // 6) Predict among extended deficiencies
                    String prediction = predictExtendedDeficiencies(dominantColor);

                    // 7) Recommendations
                    String rec = getRecommendations(prediction);

                    // 8) Append history
                    appendHistory(prediction, dominantColor);

                    // 9) Display results
                    SwingUtilities.invokeLater(() -> {
                        resultArea.append("\nDominant Color (skin area): R=" + dominantColor.getRed() +
                                " G=" + dominantColor.getGreen() + " B=" + dominantColor.getBlue() + "\n");

                        float[] hsb = Color.RGBtoHSB(dominantColor.getRed(), dominantColor.getGreen(), dominantColor.getBlue(), null);
                        resultArea.append(String.format("Hue=%.1f Sat=%.1f Val=%.1f\n", hsb[0]*360f, hsb[1]*100f, hsb[2]*100f));

                        resultArea.append("\nAI Prediction:\n" + prediction + "\n");
                        resultArea.append("\nRecommendations:\n" + rec + "\n");
                        status.setText("Analysis complete");
                    });

                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(this, "Error during analysis: " + ex.getMessage()));
                    ex.printStackTrace();
                }
            }).start();
        });

        reportBtn.addActionListener(e -> {
            if (dominantColor == null) {
                JOptionPane.showMessageDialog(this, "Analyze an image first to generate report.");
                return;
            }
            try {
                File txt = generateTextReport();
                JOptionPane.showMessageDialog(this, "Text report saved: " + txt.getAbsolutePath());
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Error saving report: " + ex.getMessage());
            }
        });

        saveHtmlBtn.addActionListener(e -> {
            if (dominantColor == null) {
                JOptionPane.showMessageDialog(this, "Analyze an image first to generate report.");
                return;
            }
            try {
                File html = generateHtmlReport();
                if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(html.toURI());
                else JOptionPane.showMessageDialog(this, "HTML saved to: " + html.getAbsolutePath());
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, "Error creating HTML report: " + ex.getMessage());
            }
        });

        printBtn.addActionListener(e -> {
            if (dominantColor == null) {
                JOptionPane.showMessageDialog(this, "Analyze an image first to print/save as PDF.");
                return;
            }
            PrinterJob pj = PrinterJob.getPrinterJob();
            pj.setPrintable(new SimplePrintable(resultArea.getText()));
            if (pj.printDialog()) {
                try {
                    pj.print();
                } catch (PrinterException ex) {
                    JOptionPane.showMessageDialog(this, "Printing error: " + ex.getMessage());
                }
            }
        });

        adminBtn.addActionListener(e -> showAdminDialog());

        chartBtn.addActionListener(e -> showChartDialog());

        simpleDetectorBtn.addActionListener(e -> {
            NutritionDetectorDialog dlg = new NutritionDetectorDialog(this);
            dlg.setLocationRelativeTo(this);
            dlg.setVisible(true);
        });

        // ensure history file exists
        try {
            if (!historyFile.exists()) historyFile.createNewFile();
        } catch (IOException ex) {
            // ignore
        }

        setVisible(true);
    }

    // -------------------------
    // Build combined skin mask using YCbCr and HSV models (strict)
    // -------------------------
    private boolean[][] buildSkinMask(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        boolean[][] mask = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = img.getRGB(x, y);
                Color c = new Color(rgb);
                int R = c.getRed(), G = c.getGreen(), B = c.getBlue();
                boolean ycbcr = isSkinYCbCr(R, G, B);
                boolean hsv = isSkinHSV(R, G, B);
                if (ycbcr && hsv) mask[y][x] = true;
                else mask[y][x] = false;
            }
        }
        return mask;
    }

    // relaxed skin mask (looser thresholds)
    private boolean[][] buildSkinMaskRelaxed(BufferedImage img) {
        int w = img.getWidth();
        int h = img.getHeight();
        boolean[][] mask = new boolean[h][w];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int rgb = img.getRGB(x, y);
                Color c = new Color(rgb);
                int R = c.getRed(), G = c.getGreen(), B = c.getBlue();
                boolean ycbcr = isSkinYCbCrRelaxed(R, G, B);
                boolean hsv = isSkinHSVRelaxed(R, G, B);
                if (ycbcr || hsv) mask[y][x] = true;
                else mask[y][x] = false;
            }
        }
        return mask;
    }

    // YCbCr skin test
    private boolean isSkinYCbCr(int R, int G, int B) {
        double Y = 0.299 * R + 0.587 * G + 0.114 * B;
        double Cb = 128 - 0.168736 * R - 0.331364 * G + 0.5 * B;
        double Cr = 128 + 0.5 * R - 0.418688 * G - 0.081312 * B;
        if (Cr > 135 && Cr < 200 && Cb > 85 && Cb < 135 && Y > 60) return true;
        return false;
    }

    private boolean isSkinYCbCrRelaxed(int R, int G, int B) {
        double Y = 0.299 * R + 0.587 * G + 0.114 * B;
        double Cb = 128 - 0.168736 * R - 0.331364 * G + 0.5 * B;
        double Cr = 128 + 0.5 * R - 0.418688 * G - 0.081312 * B;
        if (Cr > 130 && Cr < 210 && Cb > 70 && Cb < 140 && Y > 40) return true;
        return false;
    }

    // HSV skin test
    private boolean isSkinHSV(int R, int G, int B) {
        float[] hsv = rgbToHsv(R, G, B);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        if (h >= 0 && h <= 50 && s >= 0.15f && s <= 0.68f && v >= 0.25f) return true;
        return false;
    }

    private boolean isSkinHSVRelaxed(int R, int G, int B) {
        float[] hsv = rgbToHsv(R, G, B);
        float h = hsv[0], s = hsv[1], v = hsv[2];
        if (h >= 0 && h <= 60 && s >= 0.10f && s <= 0.80f && v >= 0.15f) return true;
        return false;
    }

    // RGB -> HSV (h in degrees, s and v 0..1)
    private float[] rgbToHsv(int r, int g, int b) {
        float rf = r/255f, gf = g/255f, bf = b/255f;
        float max = Math.max(rf, Math.max(gf, bf));
        float min = Math.min(rf, Math.min(gf, bf));
        float delta = max - min;
        float h = 0;
        if (delta == 0) h = 0;
        else if (max == rf) h = 60 * (((gf - bf) / delta) % 6);
        else if (max == gf) h = 60 * (((bf - rf) / delta) + 2);
        else h = 60 * (((rf - gf) / delta) + 4);
        if (h < 0) h += 360;
        float s = max == 0 ? 0 : delta / max;
        float v = max;
        return new float[]{h, s, v};
    }

    // Morphological filtering
    private boolean[][] morphClean(boolean[][] mask, int iterOpen, int iterClose) {
        boolean[][] m = mask;
        for (int i = 0; i < iterOpen; i++) m = erode(m);
        for (int i = 0; i < iterOpen; i++) m = dilate(m);
        for (int i = 0; i < iterClose; i++) m = dilate(m);
        for (int i = 0; i < iterClose; i++) m = erode(m);
        return m;
    }

    private boolean[][] erode(boolean[][] m) {
        int h = m.length, w = m[0].length;
        boolean[][] out = new boolean[h][w];
        for (int y = 1; y < h-1; y++) {
            for (int x = 1; x < w-1; x++) {
                boolean keep = true;
                for (int dy=-1; dy<=1; dy++) for (int dx=-1; dx<=1; dx++) {
                    if (!m[y+dy][x+dx]) { keep = false; break; }
                }
                out[y][x] = keep;
            }
        }
        return out;
    }

    private boolean[][] dilate(boolean[][] m) {
        int h = m.length, w = m[0].length;
        boolean[][] out = new boolean[h][w];
        for (int y = 1; y < h-1; y++) {
            for (int x = 1; x < w-1; x++) {
                boolean any = false;
                for (int dy=-1; dy<=1; dy++) for (int dx=-1; dx<=1; dx++) {
                    if (m[y+dy][x+dx]) { any = true; break; }
                }
                out[y][x] = any;
            }
        }
        return out;
    }

    // Connected components -> find largest blob bounding box
    private Rect findLargestBlobBoundingBox(boolean[][] mask) {
        int h = mask.length, w = mask[0].length;
        int[][] labels = new int[h][w];
        int label = 1;
        Map<Integer, Integer> area = new HashMap<>();
        Map<Integer, Integer> minX = new HashMap<>();
        Map<Integer, Integer> maxX = new HashMap<>();
        Map<Integer, Integer> minY = new HashMap<>();
        Map<Integer, Integer> maxY = new HashMap<>();

        for (int y = 0; y < h; y++) Arrays.fill(labels[y], 0);

        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (mask[y][x] && labels[y][x] == 0) {
                    int areaCount = 0;
                    int minx = x, maxx = x, miny = y, maxy = y;
                    ArrayDeque<int[]> q = new ArrayDeque<>();
                    q.add(new int[]{x,y});
                    labels[y][x] = label;
                    while (!q.isEmpty()) {
                        int[] p = q.removeFirst();
                        int px = p[0], py = p[1];
                        areaCount++;
                        if (px < minx) minx = px;
                        if (px > maxx) maxx = px;
                        if (py < miny) miny = py;
                        if (py > maxy) maxy = py;
                        for (int dy=-1; dy<=1; dy++) for (int dx=-1; dx<=1; dx++) {
                            int nx = px + dx, ny = py + dy;
                            if (nx >= 0 && nx < w && ny >= 0 && ny < h) {
                                if (mask[ny][nx] && labels[ny][nx] == 0) {
                                    labels[ny][nx] = label;
                                    q.add(new int[]{nx, ny});
                                }
                            }
                        }
                    }
                    area.put(label, areaCount);
                    minX.put(label, minx);
                    maxX.put(label, maxx);
                    minY.put(label, miny);
                    maxY.put(label, maxy);
                    label++;
                }
            }
        }

        if (area.isEmpty()) return null;

        int bestLabel = -1;
        int bestArea = -1;
        for (Map.Entry<Integer,Integer> e : area.entrySet()) {
            int lab = e.getKey();
            int a = e.getValue();
            if (a > bestArea) { bestArea = a; bestLabel = lab; }
        }

        if (bestArea < 100) return null;

        int bx1 = minX.get(bestLabel);
        int bx2 = maxX.get(bestLabel);
        int by1 = minY.get(bestLabel);
        int by2 = maxY.get(bestLabel);

        int padX = Math.max(5, (bx2-bx1)/8);
        int padY = Math.max(5, (by2-by1)/8);
        bx1 = Math.max(0, bx1 - padX);
        by1 = Math.max(0, by1 - padY);
        bx2 = Math.min(mask[0].length-1, bx2 + padX);
        by2 = Math.min(mask.length-1, by2 + padY);

        return new Rect(bx1, by1, bx2-bx1+1, by2-by1+1);
    }

    // simple rect class
    private static class Rect {
        int x,y,w,h;
        Rect(int x,int y,int w,int h){ this.x=x; this.y=y; this.w=w; this.h=h; }
    }

    // Create masked crop image from original using boolean mask and bbox
    private BufferedImage createMaskedCrop(BufferedImage src, boolean[][] mask, Rect bbox) {
        if (bbox.w <= 0 || bbox.h <= 0) return null;
        BufferedImage out = new BufferedImage(bbox.w, bbox.h, BufferedImage.TYPE_3BYTE_BGR);
        for (int yy = 0; yy < bbox.h; yy++) {
            for (int xx = 0; xx < bbox.w; xx++) {
                int sx = bbox.x + xx;
                int sy = bbox.y + yy;
                if (sy >= 0 && sy < mask.length && sx >= 0 && sx < mask[0].length && mask[sy][sx]) {
                    out.setRGB(xx, yy, src.getRGB(sx, sy));
                } else {
                    out.setRGB(xx, yy, (0<<16)|(0<<8)|0);
                }
            }
        }
        return out;
    }

    // K-Means on skin image to get dominant color
    private Color getDominantColorKMeans(BufferedImage img, int K) {
        java.util.List<float[]> samples = new ArrayList<>();
        int w = img.getWidth(), h = img.getHeight();
        int stepX = Math.max(1, w / 120);
        int stepY = Math.max(1, h / 120);
        for (int y = 0; y < h; y += stepY) {
            for (int x = 0; x < w; x += stepX) {
                Color c = new Color(img.getRGB(x,y));
                if (c.getRed()==0 && c.getGreen()==0 && c.getBlue()==0) continue;
                samples.add(new float[]{c.getRed(), c.getGreen(), c.getBlue()});
            }
        }
        if (samples.isEmpty()) {
            for (int y = 0; y < h; y += stepY) {
                for (int x = 0; x < w; x += stepX) {
                    Color c = new Color(img.getRGB(x,y));
                    samples.add(new float[]{c.getRed(), c.getGreen(), c.getBlue()});
                }
            }
        }
        float[][] centroids = new float[K][3];
        Random rnd = new Random(12345);
        for (int i = 0; i < K; i++) centroids[i] = samples.get(rnd.nextInt(samples.size())).clone();
        for (int iter = 0; iter < 12; iter++) {
            java.util.List<java.util.List<float[]>> groups = new ArrayList<>();
            for (int i = 0; i < K; i++) groups.add(new ArrayList<>());
            for (float[] s : samples) {
                int best = 0;
                double bestd = Double.MAX_VALUE;
                for (int c = 0; c < K; c++) {
                    double d = sqDist(s, centroids[c]);
                    if (d < bestd) { bestd = d; best = c; }
                }
                groups.get(best).add(s);
            }
            for (int c = 0; c < K; c++) {
                if (groups.get(c).isEmpty()) continue;
                double sr=0, sg=0, sb=0;
                for (float[] p : groups.get(c)) { sr+=p[0]; sg+=p[1]; sb+=p[2]; }
                centroids[c][0] = (float)(sr / groups.get(c).size());
                centroids[c][1] = (float)(sg / groups.get(c).size());
                centroids[c][2] = (float)(sb / groups.get(c).size());
            }
        }
        int[] counts = new int[K];
        for (float[] s : samples) {
            int best = 0;
            double bestd = Double.MAX_VALUE;
            for (int c = 0; c < K; c++) {
                double d = sqDist(s, centroids[c]);
                if (d < bestd) { bestd = d; best = c; }
            }
            counts[best]++;
        }
        int largest = 0;
        for (int i = 1; i < K; i++) if (counts[i] > counts[largest]) largest = i;
        int R = Math.min(255, Math.max(0, Math.round(centroids[largest][0])));
        int G = Math.min(255, Math.max(0, Math.round(centroids[largest][1])));
        int B = Math.min(255, Math.max(0, Math.round(centroids[largest][2])));
        return new Color(R, G, B);
    }

    private double sqDist(float[] a, float[] b) {
        double dr = a[0] - b[0], dg = a[1] - b[1], db = a[2] - b[2];
        return dr*dr + dg*dg + db*db;
    }

    // Extended deficiency prediction (9 classes)
    private String predictExtendedDeficiencies(Color dom) {
        float domR = dom.getRed();
        float domG = dom.getGreen();
        float domB = dom.getBlue();
        float[][] protos = new float[][] {
            {210f, 200f, 200f}, // Iron (pale)
            {230f, 210f, 120f}, // Vitamin E (yellow tint)
            {80f, 70f, 60f},    // Vitamin A (dark/dry)
            {140f, 160f, 200f}, // Protein (dull bluish)
            {255f, 140f, 140f}, // Vitamin C (redness)
            {200f, 180f, 210f}, // Vitamin D (slightly purple)
            {220f, 160f, 190f}, // Vitamin B12 (pinkish)
            {160f, 170f, 140f}, // Calcium (pale-greenish)
            {170f, 180f, 200f}  // Zinc (grey-blue)
        };
        String[] names = new String[] {
            "Iron Deficiency", "Vitamin E Deficiency", "Vitamin A Deficiency",
            "Protein Deficiency", "Vitamin C Deficiency", "Vitamin D Deficiency",
            "Vitamin B12 Deficiency", "Calcium Deficiency", "Zinc Deficiency"
        };
        float bestDist = Float.MAX_VALUE;
        int bestIdx = 0;
        for (int i = 0; i < protos.length; i++) {
            float d = (float)Math.sqrt(
                Math.pow(domR - protos[i][0], 2) +
                Math.pow(domG - protos[i][1], 2) +
                Math.pow(domB - protos[i][2], 2)
            );
            if (d < bestDist) { bestDist = d; bestIdx = i; }
        }
        String predicted = names[bestIdx];
        float[] hsb = Color.RGBtoHSB((int)domR, (int)domG, (int)domB, null);
        float hue = hsb[0]*360f, sat=hsb[1]*100f, val=hsb[2]*100f;
        if (sat < 18 && val > 65) predicted = "Iron Deficiency";
        else if (hue >=45 && hue <=70 && sat > 12) predicted = "Vitamin E Deficiency";
        else if (val < 35) predicted = "Vitamin A Deficiency";
        predicted += " (color-based automatic analysis)";
        return predicted;
    }

    // Recommendations
    private String getRecommendations(String prediction) {
        if (prediction.toLowerCase().contains("iron")) {
            return "- Increase iron-rich foods: spinach, red meat, lentils, beans, beetroot, dates.\n- Pair with vitamin C (lemon/orange) to improve absorption.\n- Consult a healthcare professional for tests.";
        }
        if (prediction.toLowerCase().contains("vitamin e")) {
            return "- Eat nuts (almonds), seeds (sunflower), vegetable oils, green leafy vegetables.\n- Include vitamin E-rich foods like avocado, wheat germ.\n- Check with doctor for supplements if severe.";
        }
        if (prediction.toLowerCase().contains("vitamin a")) {
            return "- Eat carrots, sweet potatoes, spinach, mangoes, eggs, dairy.\n- Ensure adequate dietary fats for absorption.\n- Consult doctor for deficiency testing.";
        }
        if (prediction.toLowerCase().contains("protein")) {
            return "- Increase protein intake: eggs, lean meat, fish, dairy, beans, lentils, soy products.\n- Consider protein-rich snacks like nuts and Greek yogurt.";
        }
        if (prediction.toLowerCase().contains("vitamin c")) {
            return "- Eat citrus fruits, guava, strawberries, bell peppers.\n- Vitamin C helps iron absorption and immune function.";
        }
        if (prediction.toLowerCase().contains("vitamin d")) {
            return "- Safe sun exposure and foods: fatty fish, fortified milk, egg yolks.\n- Check levels and consider supplementation if needed.";
        }
        if (prediction.toLowerCase().contains("vitamin b12")) {
            return "- Eat animal products or fortified foods; consider supplements if vegan.\n- Check blood levels with doctor.";
        }
        if (prediction.toLowerCase().contains("calcium")) {
            return "- Dairy products, fortified plant milk, leafy greens, almonds.\n- Ensure Vitamin D for absorption.";
        }
        if (prediction.toLowerCase().contains("zinc")) {
            return "- Eat meat, shellfish, legumes, seeds, nuts, dairy.\n- Zinc supports immunity and wound healing.";
        }
        return "- Balanced diet: fruits, vegetables, proteins, whole grains, and hydration.\n- Visit a healthcare professional for detailed diagnosis.";
    }

    // History logging (CSV)
    private void appendHistory(String prediction, Color dom) {
        try (FileWriter fw = new FileWriter(historyFile, true);
             BufferedWriter bw = new BufferedWriter(fw)) {
            String t = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date());
            String line = String.format("%s,%s,%d,%d,%d\n", t, prediction.replace(",", ";"), dom.getRed(), dom.getGreen(), dom.getBlue());
            bw.write(line);
        } catch (IOException ex) {
            // ignore
        }
    }

    // Generate text report
    private File generateTextReport() throws IOException {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File out = new File("report_" + timestamp + ".txt");
        try (FileWriter fw = new FileWriter(out);
             BufferedWriter bw = new BufferedWriter(fw)) {
            bw.write("Nutrition Deficiency Detection Report\n");
            bw.write("Generated: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "\n\n");
            bw.write("Dominant Color (skin): R=" + dominantColor.getRed() + " G=" + dominantColor.getGreen() + " B=" + dominantColor.getBlue() + "\n\n");
            String pred = predictExtendedDeficiencies(dominantColor);
            bw.write("AI Prediction:\n" + pred + "\n\n");
            bw.write("Recommendations:\n" + getRecommendations(pred) + "\n");
        }
        return out;
    }

    // Generate HTML report
    private File generateHtmlReport() throws IOException {
        String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File out = new File("report_" + timestamp + ".html");
        try (FileWriter fw = new FileWriter(out);
             BufferedWriter bw = new BufferedWriter(fw)) {
            bw.write("<html><head><meta charset='utf-8'><title>Nutrition Report</title></head><body>");
            bw.write("<h2>Nutrition Deficiency Detection Report</h2>");
            bw.write("<p>Generated: " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(new Date()) + "</p>");
            bw.write("<h3>Dominant Color (skin)</h3>");
            String rgb = "R=" + dominantColor.getRed() + " G=" + dominantColor.getGreen() + " B=" + dominantColor.getBlue();
            bw.write("<div style='width:120px;height:80px;border:1px solid #000;background-color:rgb(" + dominantColor.getRed() + "," + dominantColor.getGreen() + "," + dominantColor.getBlue() + ")'></div>");
            bw.write("<p>" + rgb + "</p>");
            String pred = predictExtendedDeficiencies(dominantColor);
            bw.write("<h3>AI Prediction</h3><p>" + pred + "</p>");
            bw.write("<h3>Recommendations</h3><pre>" + getRecommendations(pred) + "</pre>");
            bw.write("</body></html>");
        }
        return out;
    }

    // Admin dialog: login + view/clear history
    private void showAdminDialog() {
        JPasswordField pf = new JPasswordField();
        JTextField tf = new JTextField();
        Object[] message = {
                "Admin Username:", tf,
                "Admin Password:", pf
        };
        int option = JOptionPane.showConfirmDialog(this, message, "Admin Login", JOptionPane.OK_CANCEL_OPTION);
        if (option != JOptionPane.OK_OPTION) return;
        String user = tf.getText().trim();
        String pass = new String(pf.getPassword());
        if ("admin".equals(user) && "1234".equals(pass)) {
            JDialog dlg = new JDialog(this, "Admin Panel", true);
            dlg.setSize(720, 520);
            dlg.setLayout(new BorderLayout());
            JTextArea histArea = new JTextArea();
            histArea.setEditable(false);
            histArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
            try (BufferedReader br = new BufferedReader(new FileReader(historyFile))) {
                String line;
                StringBuilder sb = new StringBuilder();
                sb.append("Timestamp,Prediction,R,G,B\n");
                while ((line = br.readLine()) != null) sb.append(line).append("\n");
                histArea.setText(sb.toString());
            } catch (IOException ex) {
                histArea.setText("No history available.");
            }
            dlg.add(new JScrollPane(histArea), BorderLayout.CENTER);
            JPanel btns = new JPanel();
            JButton clearBtn = new JButton("Clear History");
            JButton closeBtn = new JButton("Close");
            btns.add(clearBtn);
            btns.add(closeBtn);
            dlg.add(btns, BorderLayout.SOUTH);
            clearBtn.addActionListener(ae -> {
                int res = JOptionPane.showConfirmDialog(dlg, "Clear history file forever?", "Confirm", JOptionPane.YES_NO_OPTION);
                if (res == JOptionPane.YES_OPTION) {
                    try (FileWriter fw = new FileWriter(historyFile, false)) { /* truncate */ }
                    catch (IOException ex) { ex.printStackTrace(); JOptionPane.showMessageDialog(dlg, "Error clearing history: " + ex.getMessage()); }
                    histArea.setText("History cleared.\n");
                }
            });
            closeBtn.addActionListener(ae -> dlg.dispose());
            dlg.setLocationRelativeTo(this);
            dlg.setVisible(true);
        } else {
            JOptionPane.showMessageDialog(this, "Invalid admin credentials.");
        }
    }

    // Chart dialog
    private void showChartDialog() {
        Map<String, Integer> counts = new LinkedHashMap<>();
        String[] keys = new String[]{"Iron Deficiency", "Vitamin E Deficiency", "Vitamin A Deficiency", "Protein Deficiency", "Vitamin D Deficiency", "Vitamin B12 Deficiency", "Other"};
        for (String k : keys) counts.put(k, 0);
        try (BufferedReader br = new BufferedReader(new FileReader(historyFile))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] parts = line.split(",", 2);
                if (parts.length < 2) continue;
                String pred = parts[1];
                boolean matched = false;
                for (String k : keys) {
                    if (pred.toLowerCase().contains(k.split(" ")[0].toLowerCase())) {
                        counts.put(k, counts.get(k) + 1);
                        matched = true;
                        break;
                    }
                }
                if (!matched) counts.put("Other", counts.get("Other") + 1);
            }
        } catch (IOException ex) { /* ignore */ }
        JDialog dlg = new JDialog(this, "History Chart", true);
        dlg.setSize(720, 480);
        dlg.setLayout(new BorderLayout());
        dlg.add(new ChartPanel(counts), BorderLayout.CENTER);
        JButton close = new JButton("Close");
        close.addActionListener(e -> dlg.dispose());
        dlg.add(close, BorderLayout.SOUTH);
        dlg.setLocationRelativeTo(this);
        dlg.setVisible(true);
    }

    // Printable wrapper
    private static class SimplePrintable implements Printable {
        private final String text;
        SimplePrintable(String text) { this.text = text; }
        @Override
        public int print(Graphics g, PageFormat pf, int pageIndex) throws PrinterException {
            Graphics2D g2 = (Graphics2D) g;
            g2.translate(pf.getImageableX(), pf.getImageableY());
            g2.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 10));
            int lineHeight = g2.getFontMetrics().getHeight();
            int y = 0;
            String[] lines = text.split("\n");
            int linesPerPage = (int) (pf.getImageableHeight() / lineHeight);
            int start = pageIndex * linesPerPage;
            if (start >= lines.length) return NO_SUCH_PAGE;
            for (int i = 0; i < linesPerPage && start + i < lines.length; i++) {
                g2.drawString(lines[start + i], 0, y + lineHeight);
                y += lineHeight;
            }
            return PAGE_EXISTS;
        }
    }

    // Chart panel
    private static class ChartPanel extends JPanel {
        private final Map<String, Integer> counts;
        ChartPanel(Map<String, Integer> counts) { this.counts = counts; setBackground(Color.WHITE); }
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            int w = getWidth(), h = getHeight();
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int margin = 60;
            int chartW = w - margin * 2;
            int chartH = h - margin * 2;
            g2.drawLine(margin, margin, margin, margin + chartH);
            g2.drawLine(margin, margin + chartH, margin + chartW, margin + chartH);
            int n = counts.size();
            int barW = chartW / (n * 2);
            int i = 0;
            int max = 1;
            for (int val : counts.values()) if (val > max) max = val;
            for (Map.Entry<String, Integer> e : counts.entrySet()) {
                int x = margin + (2 * i + 1) * barW;
                int barH = (int) ((double) e.getValue() / max * (chartH - 40));
                int y = margin + chartH - barH;
                int r = 100 + (i * 30) % 100;
                int gcol = 150 + (i * 20) % 100;
                int b = 200 - (i * 15) % 100;
                g2.setColor(new Color(r, gcol, b));
                g2.fillRect(x, y, barW, barH);
                g2.setColor(Color.BLACK);
                String label = e.getKey() + " (" + e.getValue() + ")";
                FontMetrics fm = g2.getFontMetrics();
                int lw = fm.stringWidth(label);
                g2.drawString(label, x - (lw - barW) / 2, margin + chartH + 15);
                i++;
            }
            g2.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 16));
            g2.drawString("History: Prediction Counts", margin, 30);
        }
    }

    // -------------------------
    // Simple detector dialog (the small UI merged here)
    // -------------------------
    private class NutritionDetectorDialog extends JDialog {
        private JLabel imgLabel;
        private JLabel resultLabel;
        private JButton uploadBtn, detectBtn, historyBtn;
        private BufferedImage currentImg;
        NutritionDetectorDialog(Frame owner) {
            super(owner, "Simple Nutrition Detector", true);
            setSize(520, 480);
            setLayout(new BorderLayout());
            JLabel title = new JLabel("Simple Nutrition Detector", JLabel.CENTER);
            title.setFont(new Font("Arial", Font.BOLD, 18));
            add(title, BorderLayout.NORTH);
            imgLabel = new JLabel("Upload an Image", JLabel.CENTER);
            imgLabel.setBorder(BorderFactory.createLineBorder(Color.GRAY, 2));
            add(imgLabel, BorderLayout.CENTER);
            JPanel buttonPanel = new JPanel(new FlowLayout());
            uploadBtn = new JButton("Upload Image");
            detectBtn = new JButton("Detect Deficiency");
            historyBtn = new JButton("History");
            buttonPanel.add(uploadBtn);
            buttonPanel.add(detectBtn);
            buttonPanel.add(historyBtn);
            add(buttonPanel, BorderLayout.SOUTH);
            resultLabel = new JLabel("Result will appear here.", JLabel.CENTER);
            resultLabel.setFont(new Font("Arial", Font.ITALIC, 14));
            add(resultLabel, BorderLayout.PAGE_END);

            uploadBtn.addActionListener(e -> {
                JFileChooser fc = new JFileChooser();
                int res = fc.showOpenDialog(NutritionDetectorDialog.this);
                if (res == JFileChooser.APPROVE_OPTION) {
                    File f = fc.getSelectedFile();
                    try {
                        currentImg = ImageIO.read(f);
                        Image scaled = currentImg.getScaledInstance(360, 320, Image.SCALE_SMOOTH);
                        imgLabel.setIcon(new ImageIcon(scaled));
                        imgLabel.setText(null);
                        resultLabel.setText("Image Uploaded Successfully!");
                    } catch (IOException ex) {
                        JOptionPane.showMessageDialog(NutritionDetectorDialog.this, "Cannot load image: " + ex.getMessage());
                    }
                }
            });

            detectBtn.addActionListener(e -> {
                if (currentImg == null) { JOptionPane.showMessageDialog(NutritionDetectorDialog.this, "Upload an image first."); return; }
                // quick average color based detection (lightweight)
                int[] avg = quickAverageColor(currentImg);
                float[] hsv = rgbToHsv(avg[0], avg[1], avg[2]);
                String pred = quickRulePredict(avg, hsv);
                resultLabel.setText("Prediction: " + pred);
                appendHistory(pred, new Color(avg[0], avg[1], avg[2]));
            });

            historyBtn.addActionListener(e -> {
                try {
                    JTextArea area = new JTextArea(20,30);
                    area.setText(new String(java.nio.file.Files.readAllBytes(historyFile.toPath())));
                    JScrollPane scroll = new JScrollPane(area);
                    JOptionPane.showMessageDialog(NutritionDetectorDialog.this, scroll, "Prediction History", JOptionPane.INFORMATION_MESSAGE);
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(NutritionDetectorDialog.this, "No history found!");
                }
            });
        }
        private int[] quickAverageColor(BufferedImage img) {
            int w = img.getWidth(), h = img.getHeight();
            long r=0,g=0,b=0; int count=0;
            int stepX = Math.max(1, w/60), stepY = Math.max(1, h/60);
            for (int y=0;y<h;y+=stepY) for (int x=0;x<w;x+=stepX) {
                Color c = new Color(img.getRGB(x,y));
                r += c.getRed(); g += c.getGreen(); b += c.getBlue(); count++;
            }
            return new int[]{(int)(r/count), (int)(g/count), (int)(b/count)};
        }
        private String quickRulePredict(int[] rgb, float[] hsv) {
            int r = rgb[0], g = rgb[1], b = rgb[2];
            float h = hsv[0], s = hsv[1]*100f, v = hsv[2]*100f;
            if (v < 40 && h < 30) return "Vitamin A Deficiency";
            if (r < 80 && g < 80 && v < 45) return "Iron Deficiency (Anemia)";
            if (h > 30 && h < 60 && s < 40) return "Vitamin D Deficiency";
            if (b < 60 && v < 50) return "Vitamin B12 Deficiency";
            return "No major deficiency detected";
        }
    }

    // Main
    public static void main(String[] args) {
        try { UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName()); } catch (Exception e) {}
        SwingUtilities.invokeLater(() -> new NutritionDeficiencyApp());
    }
}
