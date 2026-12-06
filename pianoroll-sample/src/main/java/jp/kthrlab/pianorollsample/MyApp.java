package jp.kthrlab.pianorollsample;

import java.awt.Color;
import java.io.PrintStream;
import java.util.ArrayList; //<>//
import java.util.Arrays;
import java.util.List;
import java.util.stream.LongStream;

import javax.sound.midi.Transmitter;
import javax.swing.JFrame;
import javax.swing.JMenuBar;
import javax.xml.transform.TransformerException;

import jp.crestmuse.cmx.amusaj.sp.MidiInputModule;
import jp.crestmuse.cmx.amusaj.sp.MidiOutputModule;
import jp.crestmuse.cmx.filewrappers.SCC;
import jp.crestmuse.cmx.processing.CMXController;
import jp.kthrlab.pianoroll.Channel;
import jp.kthrlab.pianoroll.cmx.PianoRollDataModelMultiChannel;
import processing.core.PApplet;
import processing.core.PImage;

public class MyApp extends ImageNotePianoRoll {
    // ================= 視線計測・実験設定 =================
    private String experimentSubjectId = "Sub00";           // 被験者ID (例: "Sub01")
    private String experimentCondition = "COMPARISON";      // 実験条件 ("COMPARISON" または "PROPOSED")
    private static final boolean USE_MOCK_GAZE = false;      // true: マウスモック, false: Tobii実機
    private static final boolean SHOW_GAZE_DEBUG = false;   // true: draw() で視線座標に半透明の円を描画
    private GazeReceiver gazeReceiver;
    // ====================================================

    List<int[]> allSongs = new ArrayList<>();
    int showSong = 1; // 表示する曲番号（デフォルト 1）
    int noteIdx = 0; // 現在のノート位置
    int currentPdfDisplayedIndex = -1;

    private MidiRecorder midiRecorder;
    private PianoTeacherModule pianoTeacherModule;
    private ReceiverModule receiver;
    private MidiOutputModule mo;

    int loopCount = 0; // 何周目か
    double hideStep = 0.2; // 1周ごとに増やす割合
    double currentHideRate = 0.0; // 現在の非表示率
    boolean loopJustReset = false; // 先頭に戻った瞬間フラグ

    int subjectId = 101; // 被験者番号を指定
    int takeCount = 0; // 保存番号の始まり（連番）

    // String rhythmState = "NONE";
    double rhythmDiff = 0.0;
    int currentMode = 0; // 0: Comparison, 1: Proposed
    boolean rhythmMode = false;
    boolean proposedMode = false;
    boolean twoMeasureRepeatMode = true; // 2小節交代モード（全モード共通）
    boolean isDemoTurn = true;           // true: お手本ターン, false: 演奏ターン
    int currentBlockIndex = 0;          // 現在の2小節ブロック番号
    String lastRhythmResult = "NONE";

    private HandMode currentHand = HandMode.RIGHT;
    private SongConfig currentSongConfig = null;

    // 左手・右手モードタブの配置座標情報 (クリック判定用)
    private float[] handTabX = new float[2];
    private float[] handTabW = new float[2];
    private float handTabY = 22;
    private float handTabH = 26;

    // モードタブの配置座標情報 (クリック判定用: Comparison, Proposed)
    private float[] tabX = new float[2];
    private float[] tabW = new float[2];
    private float tabY = 22;
    private float tabH = 26;

    // 一時中断 / 再開ボタンの配置座標情報 (クリック判定用)
    private boolean isPaused = true; // システム起動時は一時中断（待機）状態とし、勝手にお手本が始まらないようにする
    private float pauseTabX;
    private float pauseTabW;
    private float pauseTabY = 22;
    private float pauseTabH = 26;

    private Transmitter midiTransmitter;

    CMXController cmx = CMXController.getInstance();

    List<Integer> highlightCache = new ArrayList<>();

    PImage[] pdfImage;
    PImage[] pdfImage2;
    int currentImageIndex = 0;
    long lastSwitchTime = 0;
    int switchIntervalMillis = 2000; // 2秒

    IMusicData musicData;
    long lastTickPosition = 0;

    RhythmJudge rhythmJudge;

    boolean flash = false;
    long flashStartTime = 0;

    @Override
    public void setup() {
        installConsoleOutputFilter();
        super.setup();

        // 視線受信・ログ記録の開始
        currentSongConfig = RIGHT_SONGS.get(0);
        gazeReceiver = new GazeReceiver(experimentSubjectId, experimentCondition);
        gazeReceiver.setPhase("PRACTICE");
        syncGazeLogState();
        gazeReceiver.start(true, USE_MOCK_GAZE);

        cmx.showMidiInChooser(this);
        cmx.showMidiOutChooser(this);

        midiRecorder = new MidiRecorder();

        // 最初の曲（右手デフォルト）を初期読み込み
        loadSong(RIGHT_SONGS.get(0));

        setupModules();

        // pdfを表示するかどうかを指定 システム2で使用
        setPdfDisplayRule(noteIdx -> {
            for (PdfRange pr : pdfRanges) {
                if (pr.startNoteIdx == noteIdx) {
                    return new ImageNotePianoRoll.PdfDisplay(pr.pdfIndex, 1);
                }
            }
            return null;
        });
        createMenu();
    }

    @Override
    protected boolean isLearningMode() {
        return true;
    }

    @Override
    protected boolean isMaskEnabled() {
        return rhythmMode;
    }

    /**
     * Proposedモードかつカラーバー非表示機能が有効な場合のみ true を返す。
     */
    private boolean isColorbarHideFeatureEnabled() {
        return "PROPOSED".equalsIgnoreCase(experimentCondition) && isMaskEnabled();
    }

    /**
     * 現在の実験条件・曲名・カラーバー非表示設定を GazeReceiver に同期する。
     */
    private void syncGazeLogState() {
        if (gazeReceiver == null) {
            return;
        }
        String songName = (currentSongConfig != null && currentSongConfig.name != null)
                ? currentSongConfig.name
                : "";
        boolean hideEnabled = isColorbarHideFeatureEnabled();
        double hideRate = hideEnabled ? currentHideRate : 0.0;

        gazeReceiver.setCondition(experimentCondition);
        gazeReceiver.setSongName(songName);
        gazeReceiver.setColorbarHideState(hideEnabled, hideRate);
    }

    @Override
    public void draw() {
        super.draw();

        // 毎フレーム視線ログを記録
        if (gazeReceiver != null) {
            syncGazeLogState();
            gazeReceiver.logFrame();
        }

        long tickPosition = cmx.getTickPosition();

        // Comparison & Proposed 共通: 2小節交代（お手本→演奏）＆周回ごとの目隠し暗記学習
        PianoRollDataModelMultiChannel dataModelMultiChannel = (PianoRollDataModelMultiChannel) dataModel;
        if (dataModelMultiChannel != null) {
            int division = dataModelMultiChannel.getScc().getDivision();
            int beatNum = dataModelMultiChannel.getBeatNum();
            long measureTicks = (long) beatNum * division;
            long pickup = getPickupTicks();

            int totalMeasures = getTotalMeasures();
            int totalBlocks = ScoreNotationHelper.getTotalDemoBlocks(totalMeasures, pickup);

            if (isPaused) {
                // 一時中断中: CMXが動いていれば停止・消音を維持
                if (cmx.isNowPlaying()) {
                    stopMusic();
                    silenceAllChannels();
                }
            } else {
                // 曲末尾に達した際の2周目への安全リセット
                if (cmx.getMicrosecondPosition() >= cmx.getMicrosecondLength() && cmx.getMicrosecondLength() > 0) {
                    currentBlockIndex = 0;
                    isDemoTurn = true;
                    prepareInitialDemoBlock();
                    if (rhythmJudge != null) {
                        rhythmJudge.reset();
                    }
                    cmx.setTickPosition(0);
                    lastTickPosition = 0;
                    tickPosition = 0;

                    // 周回更新：小節の目隠し（暗記用マスク）を増加（Comparison & Proposed）
                    if (isMaskEnabled()) {
                        loopCount++;
                        currentHideRate = Math.min(1.0, loopCount * hideStep);
                        updateHighlightByRate(currentHideRate);
                    }
                }

                if (currentBlockIndex >= totalBlocks) {
                    currentBlockIndex = 0;
                }

                long blockStartTick = ScoreNotationHelper.getDemoBlockStartTick(currentBlockIndex, measureTicks, pickup);
                long blockEndTick = ScoreNotationHelper.getDemoBlockEndTick(currentBlockIndex, measureTicks, pickup);

                if (isDemoTurn) {
                    //  お手本ターン (2小節; 弱起ありの初回のみ3小節)  有音でお手本を自動再生
                    if (!cmx.isNowPlaying()) {
                        cmx.playMusic();
                    }

                    // 次のブロックの1音目(blockEndTick)のonsetに届く前に、15 Tick手前の安全タイミングで先回り停止
                    long safeStopTick = Math.max(blockStartTick, blockEndTick - 15);

                    if (tickPosition >= safeStopTick) {
                        stopMusic();
                        silenceAllChannels();
                        performanceData.setNotesToPlayForRange(blockStartTick, blockEndTick);
                        if (rhythmJudge != null) {
                            rhythmJudge.resetForTick(blockStartTick);
                        }
                        cmx.setTickPosition(blockStartTick);
                        lastTickPosition = blockStartTick;
                        isDemoTurn = false; // 演奏ターンへ移行
                    }
                } else {
                    //  演奏ターン (2小節; 弱起ありの初回のみ3小節)  CMXは消音、未演奏ノートがあれば停止して打鍵待ち
                    LongStream.rangeClosed(lastTickPosition, tickPosition).forEach(tick -> {
                        if (performanceData.hasNotesToPlay(tick)) {
                            stopMusic(); // 未演奏ノートがあれば停止して打鍵待ち
                        } else {
                            startMusic();
                        }
                    });

                    if (tickPosition >= blockEndTick && tickPosition >= blockStartTick) {
                        stopMusic();
                        silenceAllChannels();
                        currentBlockIndex++;

                        if (currentBlockIndex >= totalBlocks) {
                            currentBlockIndex = 0;
                            // 1周（全ブロック）完了！周回ごとの目隠し（暗記用マスク）を更新（Comparison & Proposed）
                            if (isMaskEnabled()) {
                                loopCount++;
                                currentHideRate = Math.min(1.0, loopCount * hideStep);
                                updateHighlightByRate(currentHideRate);
                            }
                        }

                        long nextBlockStartTick = ScoreNotationHelper.getDemoBlockStartTick(currentBlockIndex, measureTicks, pickup);
                        long nextBlockEndTick = ScoreNotationHelper.getDemoBlockEndTick(currentBlockIndex, measureTicks, pickup);

                        // 次のお手本ターンへ移行：このブロックのみ有音化＆末尾で音量0カットしたSCCを準備
                        prepareDemoTurn(nextBlockStartTick, nextBlockEndTick);
                        performanceData.setNotesToPlayForRange(nextBlockStartTick, nextBlockEndTick);
                        // 1音目の発音抜けを完全防止するため、シーク位置を音符onsetの5 Tick手前にセット
                        long demoSeekTick = Math.max(0, nextBlockStartTick - (nextBlockStartTick > 0 ? 5 : 0));
                        cmx.setTickPosition(demoSeekTick);
                        lastTickPosition = nextBlockStartTick;
                        isDemoTurn = true; // 次のブロックのお手本ターンへ移行
                    }
                }
            }
        }
        lastTickPosition = tickPosition;

        // === 停止時フラッシュ表示 === ★
        if (flash) {
            if (millis() - flashStartTime < 120) {

                int r = 0;
                int g = 120;
                int b = 255;

                switch (lastRhythmResult) {

                    case "OK":
                        r = 0;
                        g = 180;
                        b = 255; // 青（正常・タイミング一致）
                        break;

                    case "EARLY":
                        r = 0;
                        g = 255;
                        b = 120; // 緑（速い）
                        break;

                    case "LATE":
                        r = 255;
                        g = 170;
                        b = 0; // 鮮やかなオレンジ・イエロー（遅い）
                        break;

                    case "WRONG_NOTE":
                        r = 255;
                        g = 20;
                        b = 30; // 鮮烈な赤（誤音階・ミス）
                        break;

                    default:
                        r = 200;
                        g = 200;
                        b = 200;
                }

                pushStyle();
                noStroke();
                // 画面全体に上品なカラーオーバーレイ
                fill(r, g, b, 30);
                rect(0, 0, width, height);

                // 画面最上部に細いスタイリッシュなネオンバーを表示
                fill(r, g, b, 220);
                rect(0, 0, width, 5);
                popStyle();

            } else {
                flash = false;
            }
        }

        // カラーバーを隠すかどうかを指定 システム2で使用 コメントアウトでカラーバー非表示機能なし ★
        if (loopJustReset) {
            loopJustReset = false;

            if (!rhythmMode && isMaskEnabled()) {
                loopCount++;
                currentHideRate = Math.min(1.0, loopCount * hideStep);
                updateHighlightByRate(currentHideRate);
            }
        }

        // インタラクティブなモード切替タブバーの描画
        drawModeTabs();

        // 一時中断中のオーバーレイ案内表示
        drawPausedOverlay();

        // 視線デバッグ描画 (SHOW_GAZE_DEBUG が true の時のみ)
        if (SHOW_GAZE_DEBUG && gazeReceiver != null) {
            drawGazeDebug();
        }
    }

    private void drawGazeDebug() {
        pushStyle();
        noStroke();
        float gx = (float) (gazeReceiver.getGazeX() * width);
        float gy = (float) (gazeReceiver.getGazeY() * height);
        if (gazeReceiver.isGazeValid()) {
            fill(255, 0, 0, 120); // 有効: 赤色・半透明
        } else {
            fill(128, 128, 128, 120); // トラッキング喪失: グレー・半透明
        }
        ellipse(gx, gy, 40, 40);
        fill(255, 255, 255, 200);
        ellipse(gx, gy, 6, 6);
        popStyle();
    }

    private void drawPausedOverlay() {
        if (!isPaused) return;

        pushStyle();
        float bannerW = 440;
        float bannerH = 54;
        float bannerX = (width - bannerW) / 2f;
        float bannerY = 65;

        // 半透明ダーク背景
        fill(14, 18, 26, 225);
        stroke(255, 180, 50, 220);
        strokeWeight(1.8f);
        rect(bannerX, bannerY, bannerW, bannerH, 6);

        // テキスト
        textAlign(CENTER, CENTER);
        noStroke();
        fill(255, 200, 70);
        textSize(15);
        boolean isBeginning = (cmx.getTickPosition() == 0 && currentBlockIndex == 0);
        String mainText = isBeginning
                ? "STANDBY - Press SPACE to Start"
                : "PAUSED - Press SPACE to Resume";
        text(mainText, bannerX + bannerW / 2f, bannerY + 20);

        fill(180, 195, 215, 220);
        textSize(11.5f);
        text("Click button or press [SPACE] to play", bannerX + bannerW / 2f, bannerY + 38);
        popStyle();
    }

    private void drawModeTabs() {
        pushStyle();
        textSize(11.5f);
        textAlign(CENTER, CENTER);

        String[] handLabels = new String[]{"Right Hand", "Left Hand"};
        String[] tabLabels = new String[2];
        if (currentMode == 0) {
            tabLabels[0] = isPaused ? "Comparison (PAUSED)" : (isDemoTurn ? "Comparison (DEMO)" : "Comparison (PLAY)");
        } else {
            tabLabels[0] = "Comparison";
        }
        if (currentMode == 1) {
            tabLabels[1] = isPaused ? "Proposed (PAUSED)" : (isDemoTurn ? "Proposed (DEMO)" : "Proposed (PLAY)");
        } else {
            tabLabels[1] = "Proposed";
        }

        boolean isBeginning = (cmx.getTickPosition() == 0 && currentBlockIndex == 0);
        String pauseLabel = isPaused ? (isBeginning ? "Start (Space)" : "Resume (Space)") : "Pause (Space)";

        float paddingX = 10;
        float spacing = 8;
        float groupGap = 18;

        for (int i = 0; i < 2; i++) {
            handTabW[i] = textWidth(handLabels[i]) + paddingX * 2;
        }
        for (int i = 0; i < 2; i++) {
            tabW[i] = textWidth(tabLabels[i]) + paddingX * 2;
        }
        pauseTabW = textWidth(pauseLabel) + paddingX * 2;

        // 画面右上から左に向かって配置: [Pause/Resume] | [Right Hand] [Left Hand] | [Comparison] [Proposed]
        float rightMargin = 20;
        float currentX = width - rightMargin;

        // Mode タブ (右側グループ: 1(Proposed), 0(Comparison))
        for (int i = 1; i >= 0; i--) {
            currentX -= tabW[i];
            tabX[i] = currentX;
            currentX -= spacing;
        }

        // グループ間の間隔
        currentX -= (groupGap - spacing);

        // Hand タブ (中央グループ: 1(Left), 0(Right))
        for (int i = 1; i >= 0; i--) {
            currentX -= handTabW[i];
            handTabX[i] = currentX;
            currentX -= spacing;
        }

        // グループ間の間隔
        currentX -= (groupGap - spacing);

        // Pause/Resume ボタン (左側グループ)
        currentX -= pauseTabW;
        pauseTabX = currentX;

        // HandグループとModeグループの間の縦セパレーター線
        float dividerX = handTabX[1] + handTabW[1] + groupGap / 2f;
        stroke(60, 75, 100, 150);
        strokeWeight(1.2f);
        line(dividerX, tabY + 4, dividerX, tabY + tabH - 4);

        // PauseボタンとHandグループの間の縦セパレーター線
        float pauseDividerX = pauseTabX + pauseTabW + groupGap / 2f;
        line(pauseDividerX, tabY + 4, pauseDividerX, tabY + tabH - 4);

        // === Pause / Resume ボタンの描画 ===
        {
            boolean isHover = mouseX >= pauseTabX && mouseX <= pauseTabX + pauseTabW &&
                              mouseY >= pauseTabY && mouseY <= pauseTabY + pauseTabH;

            int strokeR, strokeG, strokeB;
            int textR, textG, textB;

            if (isPaused) {
                // 一時中断中: ネオンゴールド / オレンジで目立たせる（開始を促す）
                strokeR = 255; strokeG = 180; strokeB = 50;
                textR = 255; textG = 200; textB = 80;
            } else {
                // 実行中: クールシアン / ブルー
                strokeR = 60; strokeG = 190; strokeB = 220;
                textR = 120; textG = 210; textB = 240;
            }

            fill(14, 18, 26, isPaused ? 245 : (isHover ? 210 : 170));
            stroke(strokeR, strokeG, strokeB, isPaused ? 255 : (isHover ? 200 : 130));
            strokeWeight(isPaused ? 1.8f : (isHover ? 1.4f : 1.0f));
            rect(pauseTabX, pauseTabY, pauseTabW, pauseTabH, 4);

            if (isPaused) {
                noStroke();
                fill(strokeR, strokeG, strokeB, 240);
                rect(pauseTabX + 3, pauseTabY + pauseTabH - 2.5f, pauseTabW - 6, 2.5f, 1);
            }

            noStroke();
            fill(textR, textG, textB);
            text(pauseLabel, pauseTabX + pauseTabW / 2f, pauseTabY + pauseTabH / 2f - (isPaused ? 1.5f : 1f));
        }

        // === Hand タブの描画 ===
        for (int i = 0; i < 2; i++) {
            boolean isActive = (i == 0 && currentHand == HandMode.RIGHT) || (i == 1 && currentHand == HandMode.LEFT);
            int strokeR, strokeG, strokeB;
            int textR, textG, textB;

            if (i == 0) {
                // 右手: ネオンレッド/コーラル
                strokeR = 255; strokeG = 75; strokeB = 95;
                textR = 255; textG = 120; textB = 140;
            } else {
                // 左手: ネオンシアン/ブルー
                strokeR = 0; strokeG = 210; strokeB = 255;
                textR = 80; textG = 225; textB = 255;
            }

            boolean isHover = mouseX >= handTabX[i] && mouseX <= handTabX[i] + handTabW[i] &&
                              mouseY >= handTabY && mouseY <= handTabY + handTabH;

            fill(14, 18, 26, isActive ? 245 : (isHover ? 200 : 160));
            stroke(strokeR, strokeG, strokeB, isActive ? 255 : (isHover ? 180 : 120));
            strokeWeight(isActive ? 1.8f : 1.0f);
            rect(handTabX[i], handTabY, handTabW[i], handTabH, 4);

            if (isActive) {
                noStroke();
                fill(strokeR, strokeG, strokeB, 240);
                rect(handTabX[i] + 3, handTabY + handTabH - 2.5f, handTabW[i] - 6, 2.5f, 1);
            }

            noStroke();
            fill(isActive ? textR : (isHover ? 240 : 180),
                 isActive ? textG : (isHover ? 245 : 190),
                 isActive ? textB : (isHover ? 255 : 205));
            text(handLabels[i], handTabX[i] + handTabW[i] / 2f, handTabY + handTabH / 2f - (isActive ? 1.5f : 1f));
        }

        // === Mode タブの描画 ===
        for (int i = 0; i < 2; i++) {
            boolean isActive = (i == currentMode);
            int strokeR = 75, strokeG = 90, strokeB = 115;
            int textR = 170, textG = 180, textB = 200;

            if (i == 0 && isActive) {
                if (isDemoTurn) {
                    strokeR = 255; strokeG = 180; strokeB = 50; // ネオンオレンジ（お手本）
                    textR = 255; textG = 190; textB = 70;
                } else {
                    strokeR = 50; strokeG = 220; strokeB = 120; // ネオングリーン（演奏）
                    textR = 80; textG = 235; textB = 140;
                }
            } else if (i == 1 && isActive) {
                if (isDemoTurn) {
                    strokeR = 255; strokeG = 180; strokeB = 50; // ネオンオレンジ（お手本）
                    textR = 255; textG = 190; textB = 70;
                } else {
                    strokeR = 180; strokeG = 80; strokeB = 255; // ネオンパープル/バイオレット（Proposed演奏）
                    textR = 210; textG = 130; textB = 255;
                }
            }

            boolean isHover = mouseX >= tabX[i] && mouseX <= tabX[i] + tabW[i] &&
                              mouseY >= tabY && mouseY <= tabY + tabH;

            // 各タブの独立した境界線と背景
            fill(14, 18, 26, isActive ? 245 : (isHover ? 200 : 160));
            stroke(strokeR, strokeG, strokeB, isActive ? 255 : (isHover ? 200 : 140));
            strokeWeight(isActive ? 1.8f : 1.0f);
            rect(tabX[i], tabY, tabW[i], tabH, 4);

            // アクティブタブの下部発光インジケーターバー
            if (isActive) {
                noStroke();
                fill(strokeR, strokeG, strokeB, 240);
                rect(tabX[i] + 3, tabY + tabH - 2.5f, tabW[i] - 6, 2.5f, 1);
            }

            // テキスト描画
            noStroke();
            fill(isActive ? textR : (isHover ? 240 : textR),
                 isActive ? textG : (isHover ? 245 : textG),
                 isActive ? textB : (isHover ? 255 : textB));
            text(tabLabels[i], tabX[i] + tabW[i] / 2f, tabY + tabH / 2f - (isActive ? 1.5f : 1f));
        }
        popStyle();
    }

    @Override
    public void mousePressed() {
        super.mousePressed();

        // 一時中断 / 再開ボタンのクリック判定
        if (mouseX >= pauseTabX && mouseX <= pauseTabX + pauseTabW &&
            mouseY >= pauseTabY && mouseY <= pauseTabY + pauseTabH) {
            togglePause();
            return;
        }

        // 手切り替えタブのクリック判定
        for (int i = 0; i < 2; i++) {
            if (mouseX >= handTabX[i] && mouseX <= handTabX[i] + handTabW[i] &&
                mouseY >= handTabY && mouseY <= handTabY + handTabH) {
                setHand(i == 0 ? HandMode.RIGHT : HandMode.LEFT);
                return;
            }
        }

        // モードタブのクリック判定 (0: Comparison, 1: Proposed)
        for (int i = 0; i < 2; i++) {
            if (mouseX >= tabX[i] && mouseX <= tabX[i] + tabW[i] &&
                mouseY >= tabY && mouseY <= tabY + tabH) {
                setAppMode(i);
                break;
            }
        }
    }

    // ★
    public void setRhythmResult(String result) {
        lastRhythmResult = result;
        flash = true;
        flashStartTime = millis();
    }

    void updateHighlightByRate(double rate) {
        highlightCache.clear();
        if (dataModel == null) return;

        PianoRollDataModelMultiChannel dataModelMultiChannel = (PianoRollDataModelMultiChannel) dataModel;
        int division = dataModelMultiChannel.getScc().getDivision();
        int beatNum = dataModelMultiChannel.getBeatNum();
        int measureTicks = beatNum * division;

        // 総小節数の取得
        int totalMeasures = getTotalMeasures();
        int hideMeasureCount = (int) Math.round(totalMeasures * rate);

        // 小節インデックスをシャッフル
        List<Integer> measureIndexes = new ArrayList<>();
        for (int i = 0; i < totalMeasures; i++) {
            measureIndexes.add(i);
        }
        java.util.Collections.shuffle(measureIndexes);

        // 隠す小節を決定
        List<Integer> targetMeasures = new ArrayList<>();
        for (int i = 0; i < hideMeasureCount; i++) {
            targetMeasures.add(measureIndexes.get(i));
        }

        // 隠す小節に属するノートインデックスを highlightCache に追加
        if (!dataModelMultiChannel.getChannels().isEmpty()) {
            int mainChannelNum = dataModelMultiChannel.getChannels().get(0).channel_number;
            var part = dataModelMultiChannel.getPart(mainChannelNum); // 主旋律パート
            if (part != null && part.getNoteOnlyList() != null) {
                var notes = part.getNoteOnlyList();
                for (int i = 0; i < notes.length; i++) {
                    int noteMeasure = getMeasureIndex(notes[i].onset(), measureTicks);
                    if (targetMeasures.contains(noteMeasure)) {
                        highlightCache.add(i);
                    }
                }
            }
        }

        setHighlightIndexes(highlightCache);
        syncGazeLogState();
    }




    private void setupModules() {
        try {
            MidiInputModule mi = cmx.createMidiIn(); // 入力モジュール
            mo = cmx.createMidiOut(); // 出力モジュール

            pianoTeacherModule = new PianoTeacherModule(
                    musicData.getScc().toDataSet(),
                    performanceData, rhythmJudge, this);

            receiver = new ReceiverModule(musicData.getScc().toDataSet(), midiRecorder, performanceData);
            receiver.setGazeReceiver(gazeReceiver);
            receiver.setApp(this);

            cmx.addSPModule(mi);
            cmx.addSPModule(receiver);
            cmx.addSPModule(pianoTeacherModule);
            cmx.addSPModule(mo);

            cmx.connect(mi, 0, receiver, 0);
            cmx.connect(receiver, 0, pianoTeacherModule, 0);
            cmx.connect(pianoTeacherModule, 0, mo, 0);

            cmx.startSP();

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private void hideDefaultTitleBar() {
        JFrame frame = (JFrame) ((processing.awt.PSurfaceAWT.SmoothCanvas) getSurface().getNative()).getFrame();
        frame.removeNotify();
        frame.setUndecorated(true);
        frame.addNotify();
    }

    void startMusic() {
        if (!cmx.isNowPlaying()) {
            cmx.playMusic();
        }
        if (rhythmMode || currentMode == 0) {
            flash = true;
            flashStartTime = millis();
        }
    }

    void stopMusic() {
        if (cmx.isNowPlaying()) {
            cmx.stopMusic();
        }
    }

    public boolean isPaused() {
        return isPaused;
    }

    public void setPaused(boolean paused) {
        if (this.isPaused == paused) return;
        this.isPaused = paused;
        if (isPaused) {
            stopMusic();
            silenceAllChannels();
        } else {
            if (isDemoTurn) {
                if (!cmx.isNowPlaying()) {
                    cmx.playMusic();
                }
            } else {
                long tick = cmx.getTickPosition();
                if (performanceData != null && !performanceData.hasNotesToPlay(tick)) {
                    if (!cmx.isNowPlaying()) {
                        cmx.playMusic();
                    }
                }
            }
        }
    }

    public void togglePause() {
        setPaused(!isPaused);
    }

    private void setPartVolume(int volume) {
        if (musicData != null && musicData.getScc() != null) {
            try {
                long currentTick = cmx.getTickPosition();
                Arrays.stream(musicData.getScc().toDataSet().getPartList()).forEach(part -> {
                    part.addControlChange(0, 7, volume);
                    part.addControlChange(currentTick, 7, volume);
                });
            } catch (Exception e) {
                // 無視
            }
        }
    }

    public boolean shouldMuteMidiOutput() {
        return isPaused() || !isDemoTurn;
    }

    private void silenceAllChannels() {
        if (musicData != null) {
            javax.sound.midi.Sequence silentSeq = musicData.getSilentSequence();
            if (silentSeq != null) {
                cmx.smfread(silentSeq);
                return;
            }
            if (musicData.getScc() != null) {
                cmx.smfread(musicData.getScc());
            }
        }
    }

    private void prepareDemoTurn(long blockStartTick, long blockEndTick) {
        if (musicData != null) {
            SCC demoScc = musicData.getSccForDemoBlock(blockStartTick, blockEndTick);
            if (demoScc != null) {
                cmx.smfread(demoScc);
            }
        }
    }

    private void prepareInitialDemoBlock() {
        if (!(dataModel instanceof PianoRollDataModelMultiChannel dataModelMultiChannel)) {
            return;
        }
        long measureTicks = (long) dataModelMultiChannel.getBeatNum() * dataModelMultiChannel.getScc().getDivision();
        long pickup = getPickupTicks();
        long blockStartTick = ScoreNotationHelper.getDemoBlockStartTick(0, measureTicks, pickup);
        long blockEndTick = ScoreNotationHelper.getDemoBlockEndTick(0, measureTicks, pickup);
        prepareDemoTurn(blockStartTick, blockEndTick);
        if (performanceData != null) {
            performanceData.setNotesToPlayForRange(blockStartTick, blockEndTick);
        }
    }

    void setAppMode(int modeIndex) {
        setPaused(true);
        stopMusic();
        silenceAllChannels();
        loopCount = 0;
        currentHideRate = 0.0;
        highlightCache.clear();
        setHighlightIndexes(highlightCache);

        currentMode = modeIndex;
        rhythmMode = (modeIndex == 1);
        proposedMode = (modeIndex == 1);
        experimentCondition = (modeIndex == 1) ? "PROPOSED" : "COMPARISON";
        syncGazeLogState();
        twoMeasureRepeatMode = true;
        isDemoTurn = true;
        currentBlockIndex = 0;

        prepareInitialDemoBlock();

        cmx.setTickPosition(0);
        lastTickPosition = 0;
        if (rhythmJudge != null) {
            rhythmJudge.reset();
        }
    }

    @Override
    public void drawCurrentNote() {
        super.drawCurrentNote();

        // お手本ターン中の鍵盤ハイライトは行わない（演奏時のみsuper.drawCurrentNoteでハイライト）
    }

    private void drawKeyHighlight(int currentNote) {
        if (!(keyboard instanceof jp.kthrlab.pianoroll.HorizontalKeyboard)) return;
        jp.kthrlab.pianoroll.HorizontalKeyboard hk = (jp.kthrlab.pianoroll.HorizontalKeyboard) keyboard;

        float x;
        boolean isWhite = jp.kthrlab.pianoroll.Keyboard.isWhiteKey(currentNote);

        if (isWhite) {
            int whiteIndex = 0;
            for (int nn = hk.getFirstNn(); nn < currentNote; nn++) {
                if (jp.kthrlab.pianoroll.Keyboard.isWhiteKey(nn)) whiteIndex++;
            }
            if (whiteIndex < hk.whiteKeyX.size()) {
                x = hk.whiteKeyX.get(whiteIndex);
            } else return;
        } else {
            int blackIndex = 0;
            for (int nn = hk.getFirstNn(); nn < currentNote; nn++) {
                if (!jp.kthrlab.pianoroll.Keyboard.isWhiteKey(nn)) blackIndex++;
            }
            if (blackIndex < hk.blackKeyX.size()) {
                x = hk.blackKeyX.get(blackIndex);
            } else return;
        }

        if (x >= getDynamicScoreLeftX() - 10 && x < getDynamicScoreRightX() - 10) return;

        float w = isWhite ? hk.getWhiteKeyWidth() : hk.getBlackKeyWidth();
        float h = isWhite ? hk.getWhiteKeyHeight() : hk.getBlackKeyHeight();
        float y = hk.getKeyboardY();

        int hr = (currentHand == HandMode.LEFT) ? 0 : 255;
        int hg = (currentHand == HandMode.LEFT) ? 210 : 150;
        int hb = (currentHand == HandMode.LEFT) ? 255 : 50;

        pushStyle();
        noStroke();
        for (int i = 0; i < 5; i++) {
            fill(hr, hg, hb, 45 - i * 9);
            rect(x - i, y - i, w + i * 2, h + i * 2, 3);
        }
        fill(hr, hg, hb, 210);
        rect(x, y, w, h, 2);
        fill(Math.min(255, hr + 80), Math.min(255, hg + 60), Math.min(255, hb + 60));
        rect(x + 1, y, w - 2, 4);
        popStyle();
    }

    void createMenu() {
        JFrame frame = (JFrame) ((processing.awt.PSurfaceAWT.SmoothCanvas) getSurface().getNative()).getFrame();

        javax.swing.JMenuBar menuBar = new javax.swing.JMenuBar();

        javax.swing.JMenu settingsMenu = new javax.swing.JMenu("Options");
        javax.swing.JMenuItem pauseItem = new javax.swing.JMenuItem("Pause / Resume (Space)");
        pauseItem.addActionListener(e -> {
            togglePause();
        });
        settingsMenu.add(pauseItem);

        javax.swing.JMenuItem saveMidiItem = new javax.swing.JMenuItem("Save MIDI (S)");
        saveMidiItem.addActionListener(e -> {
            stopMusic();
            String filename = "C:\\Users\\songo\\PianoPerformanceSupport\\pianoroll-sample\\midi\\" +
                    "subject" + subjectId + "_take" + takeCount + ".mid";

            midiRecorder.save(filename);
            takeCount++;

            midiRecorder.reset();
        });
        settingsMenu.add(saveMidiItem);
        menuBar.add(settingsMenu);

        // 曲切り替え用メニューを追加（現在の手に応じたリストを表示）
        String songsMenuLabel = (currentHand == HandMode.RIGHT) ? "Songs (Right Hand)" : "Songs (Left Hand)";
        javax.swing.JMenu songsMenu = new javax.swing.JMenu(songsMenuLabel);
        List<SongConfig> currentSongs = (currentHand == HandMode.RIGHT) ? RIGHT_SONGS : LEFT_SONGS;
        for (SongConfig song : currentSongs) {
            javax.swing.JMenuItem songItem = new javax.swing.JMenuItem(song.name);
            songItem.addActionListener(e -> {
                loadSong(song);
            });
            songsMenu.add(songItem);
        }
        menuBar.add(songsMenu);

        frame.setJMenuBar(menuBar);
        frame.revalidate();
    }

    public void setHand(HandMode hand) {
        if (this.currentHand == hand) return;
        setPaused(true);
        stopMusic();
        silenceAllChannels();
        this.currentHand = hand;
        setHandMode(hand);

        if (hand == HandMode.LEFT) {
            loadSong(LEFT_SONGS.get(0));
        } else {
            loadSong(RIGHT_SONGS.get(0));
        }
        createMenu();
    }

    public static class SongConfig {
        public final String name;
        public final String midiFile;
        public final String[] pdfFiles;
        public final HandMode hand;
        public final int beatNum;
        public final int beatDenom;

        public SongConfig(String name, String midiFile, String[] pdfFiles, HandMode hand, int beatNum, int beatDenom) {
            this.name = name;
            this.midiFile = midiFile;
            this.pdfFiles = pdfFiles;
            this.hand = hand;
            this.beatNum = beatNum;
            this.beatDenom = beatDenom;
        }

        public SongConfig(String name, String midiFile, String[] pdfFiles, HandMode hand) {
            int[] ts = detectTimeSignature(midiFile);
            this.name = name;
            this.midiFile = midiFile;
            this.pdfFiles = pdfFiles;
            this.hand = hand;
            this.beatNum = ts[0];
            this.beatDenom = ts[1];
        }

        public SongConfig(String name, String midiFile, String[] pdfFiles) {
            this(name, midiFile, pdfFiles, HandMode.RIGHT);
        }
    }

    /**
     * MIDIファイルから拍子（分子・分母）を自動検出する
     */
    public static int[] detectTimeSignature(String midiResource) {
        try (var in = MyApp.class.getClassLoader().getResourceAsStream(midiResource)) {
            if (in != null) {
                var seq = javax.sound.midi.MidiSystem.getSequence(in);
                for (var track : seq.getTracks()) {
                    for (int i = 0; i < track.size(); i++) {
                        var ev = track.get(i);
                        if (ev.getMessage() instanceof javax.sound.midi.MetaMessage mm) {
                            if (mm.getType() == 0x58) {
                                byte[] d = mm.getData();
                                int num = d[0] & 0xFF;
                                int den = 1 << (d[1] & 0xFF);
                                if (num > 1 && den > 0) {
                                    return new int[]{num, den};
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            // fallback
        }
        return new int[]{4, 4};
    }

    static final List<SongConfig> RIGHT_SONGS = List.of(
        new SongConfig(
            "きらきら星 (Kirakira)",
            "kirakira2.mid",
            new String[]{
                "/kirakira_0to3.pdf",
                "/kirakira_4to6.pdf",
                "/kirakira_7to10.pdf",
                "/kirakira_11to13.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲1 (Ex1)",
            "ex1.mid",
            new String[]{
                "/ex1_0to5.pdf", "/ex1_6to8.pdf", "/ex1_9to12.pdf", "/ex1_13to15.pdf",
                "/ex1_16to21.pdf", "/ex1_22to24.pdf", "/ex1_25to29.pdf", "/ex1_30to31.pdf",
                "/ex1_32to37.pdf", "/ex1_38to40.pdf", "/ex1_41to46.pdf", "/ex1_47to49.pdf",
                "/ex1_50to53.pdf", "/ex1_54to57.pdf", "/ex1_58to61.pdf", "/ex1_62to65.pdf",
                "/ex1_66.pdf", "/ex1_67.pdf", "/ex1_68to71.pdf", "/ex1_72to74.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲2 (Ex2)",
            "ex2.mid",
            new String[]{
                "/ex2_0to4.pdf", "/ex2_5to6.pdf", "/ex2_7to10.pdf", "/ex2_11to14.pdf",
                "/ex2_15to18.pdf", "/ex2_19to22.pdf", "/ex2_23to26.pdf", "/ex2_27to30.pdf",
                "/ex2_31to34.pdf", "/ex2_35to38.pdf", "/ex2_39to44.pdf", "/ex2_45to47.pdf",
                "/ex2_48to51.pdf", "/ex2_52to53.pdf", "/ex2_54to57.pdf", "/ex2_58to60.pdf",
                "/ex2_61to64.pdf", "/ex2_65to68.pdf", "/ex2_69to73.pdf", "/ex2_74.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲3 (Ex3)",
            "new_ex3_17.mid",
            new String[]{
                "/ex3_0to2.pdf", "/ex3_3to5.pdf", "/ex3_6to11.pdf", "/ex3_12.pdf",
                "/ex3_13to15.pdf", "/ex3_16to18.pdf", "/ex3_19to24.pdf", "/ex3_25to26.pdf",
                "/ex3_27to32.pdf", "/ex3_33to38.pdf", "/ex3_39to44.pdf", "/ex3_45.pdf",
                "/ex3_46to48.pdf", "/ex3_49to51.pdf", "/ex3_52to57.pdf", "/ex3_58.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲4 (Ex4)",
            "new_ex4_37.mid",
            new String[]{
                "/ex4_0to5.pdf", "/ex4_6to8.pdf", "/ex4_9to13.pdf", "/ex4_14to15.pdf",
                "/ex4_16to21.pdf", "/ex4_22to24.pdf", "/ex4_25to29.pdf", "/ex4_30.pdf",
                "/ex4_31to36.pdf", "/ex4_37to39.pdf", "/ex4_40to45.pdf", "/ex4_46to48.pdf",
                "/ex4_49to51.pdf", "/ex4_52to57.pdf", "/ex4_58to62.pdf", "/ex4_63to64.pdf",
                "/ex4_65to70.pdf", "/ex4_71to73.pdf", "/ex4_74to78.pdf", "/ex4_79to80.pdf",
                "/ex4_81to86.pdf", "/ex4_87to89.pdf", "/ex4_90to94.pdf", "/ex4_95.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲5 (Ex5)",
            "ex5.mid",
            new String[]{
                "/ex5_0to2.pdf", "/ex5_3to7.pdf", "/ex5_8to13.pdf", "/ex5_14to15.pdf",
                "/ex5_16to20.pdf", "/ex5_21to27.pdf", "/ex5_28to32.pdf", "/ex5_33to35.pdf",
                "/ex5_36to40.pdf", "/ex5_41to44.pdf", "/ex5_45to50.pdf", "/ex5_51to56.pdf",
                "/ex5_57to62.pdf", "/ex5_63to66.pdf", "/ex5_67to74.pdf", "/ex5_75to76.pdf"
            },
            HandMode.RIGHT,
            4, 4
        ),
        new SongConfig(
            "練習曲6 (Ex6)",
            "new_ex6__56.mid",
            new String[]{
                "/ex6_0to3.pdf", "/ex6_4to6.pdf", "/ex6_7to9.pdf", "/ex6_10.pdf",
                "/ex6_11to14.pdf", "/ex6_15to17.pdf", "/ex6_18to21.pdf", "/ex6_22to23.pdf",
                "/ex6_24to28.pdf", "/ex6_29to31.pdf", "/ex6_32to36.pdf", "/ex6_37to39.pdf",
                "/ex6_40to44.pdf", "/ex6_45to50.pdf", "/ex6_51to54.pdf", "/ex6_55to57.pdf"
            },
            HandMode.RIGHT,
            4, 4
        )
    );

    static final List<SongConfig> LEFT_SONGS = List.of(
        new SongConfig(
            "きらきら星 (Kirakira)",
            "kirakira_L.mid",
            new String[0],
            HandMode.LEFT,
            4, 4
        )
    );

    private static boolean consoleOutputFilterInstalled = false;

    static synchronized void installConsoleOutputFilter() {
        if (consoleOutputFilterInstalled) {
            return;
        }
        System.setOut(createFilteredPrintStream(System.out, "isNowPlaying(): "));
        System.setErr(createFilteredPrintStream(System.err, "(SMFPlayer) start playing"));
        consoleOutputFilterInstalled = true;
    }

    static PrintStream createFilteredPrintStream(PrintStream delegate, String suppressedPrefix) {
        return new PrintStream(delegate, true) {
            @Override
            public void println(String x) {
                if (x != null && x.startsWith(suppressedPrefix)) {
                    return;
                }
                delegate.println(x);
            }

            @Override
            public void println(Object x) {
                if (x != null && String.valueOf(x).startsWith(suppressedPrefix)) {
                    return;
                }
                delegate.println(x);
            }

            @Override
            public void print(String s) {
                if (s != null && s.startsWith(suppressedPrefix)) {
                    return;
                }
                delegate.print(s);
            }
        };
    }

    public static void main(String[] args) {
        installConsoleOutputFilter();
        PApplet.main(new String[] { MyApp.class.getName() });
    }

    @Override
    public void keyPressed() {
        super.keyPressed();
        switch (keyCode) {
            case ENTER -> startMusic();
            case BACKSPACE -> stopMusic();
            //case ENTER -> setPaused(false);
            //case BACKSPACE -> setPaused(true);
        }

        if (key == ' ') {
            togglePause();
        }

        if (key == 'p' || key == 'P') {
            togglePause();
        }

        if (key == 's' || key == 'S') {
            stopMusic();
            String filename = "C:\\Users\\songo\\PianoPerformanceSupport\\pianoroll-sample\\midi\\" +
                    "subject" + subjectId + "_take" + takeCount + ".mid";

            midiRecorder.save(filename);
            takeCount++;

            midiRecorder.reset();
        }

        if (key == 'h' || key == 'H') {
            setHand(currentHand == HandMode.RIGHT ? HandMode.LEFT : HandMode.RIGHT);
        }

        if (key == 't' || key == 'T') {
            if (gazeReceiver != null) {
                String currentPhase = gazeReceiver.getPhase();
                String nextPhase = "PRACTICE".equalsIgnoreCase(currentPhase) ? "TEST" : "PRACTICE";
                gazeReceiver.setPhase(nextPhase);
                //System.out.println("[Gaze] フェーズを切り替えました: " + nextPhase);
            }
        }
    }

    @Override
    public void exit() {
        if (gazeReceiver != null) {
            gazeReceiver.stop();
        }
        super.exit();
    }

    private void loadSong(SongConfig song) {
        setPaused(true);
        stopMusic();
        this.currentSongConfig = song;
        this.currentHand = song.hand;
        setHandMode(song.hand);
        setBeatDenom(song.beatDenom);
        setPickupTicks(ScoreNotationHelper.detectPickupTicks(song.midiFile));

        musicData = new MusicData(
                song.midiFile,
                timeline.getSpan().intValue(),
                0,
                song.beatNum,
                48,
                1,
                12);

        // カラーバーの色（左手と右手で色を変更する）
        List<Color> colors;
        if (song.hand == HandMode.LEFT) {
            // 左手用カラーパレット (ネオンシアン, ネオンブルー, ネオンパープル, ネオンマゼンタ)
            colors = new ArrayList<>(Arrays.asList(
                    new Color(0, 210, 255),    // ネオンシアン
                    new Color(64, 140, 255),   // ネオンブルー
                    new Color(180, 80, 255),   // ネオンパープル
                    new Color(255, 60, 200)    // ネオンマゼンタ
            ));
        } else {
            // 右手用カラーパレット (ネオンレッド, ネオンオレンジ, ネオンイエロー, ネオングリーン)
            colors = new ArrayList<>(Arrays.asList(
                    new Color(255, 50, 80),    // ネオンレッド
                    new Color(255, 120, 0),    // ネオンオレンジ
                    new Color(255, 255, 0),    // ネオンイエロー
                    new Color(50, 255, 150)    // ネオングリーン
            ));
        }
        List<Channel> channels = new ArrayList<Channel>();
        try {
            Arrays.stream(musicData.getScc().toDataSet().getPartList()).forEachOrdered(part -> {
                Channel channel = new Channel(
                        part.channel(),
                        part.prognum(),
                        "",
                        colors.get(part.channel() % colors.size()));
                channels.add(channel);

                // Mute CMX SMF player by default so timeline advancement never leaks sound in any mode
                part.addControlChange(0, 7, 0);
                part.addControlChange(1, 7, 0);
            });
        } catch (TransformerException e) {
            throw new RuntimeException(e);
        }

        cmx.smfread(musicData.getScc());

        try {
            performanceData = new PerformanceData(musicData.getScc().toDataSet());
            rhythmJudge = new RhythmJudge(musicData.getScc().toDataSet());
        } catch (TransformerException e) {
            throw new RuntimeException(e);
        }

        dataModel = new PianoRollDataModelMultiChannel(
                2,
                2 + 12,
                song.beatNum,
                channels,
                musicData.getScc());

        // PDFのスライスを読み込む
        loadMultiplePdfSlices(song.pdfFiles);


        // モジュール側の参照を新曲用にアップデート
        if (pianoTeacherModule != null) {
            try {
                pianoTeacherModule.updateSongData(musicData.getScc().toDataSet(), performanceData, rhythmJudge);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
        if (receiver != null) {
            try {
                receiver.updateSccDataSet(musicData.getScc().toDataSet());
                receiver.updatePerformanceData(performanceData);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        // 表示位置と状態を初期化
        cmx.setTickPosition(0);
        lastTickPosition = 0;
        noteIdx = 0;
        loopCount = 0;
        currentHideRate = 0.0;
        highlightCache.clear();
        setHighlightIndexes(highlightCache);
        loopJustReset = false;
        isDemoTurn = true;
        currentBlockIndex = 0;

        twoMeasureRepeatMode = true;
        prepareInitialDemoBlock();
        
        if (rhythmJudge != null) {
            rhythmJudge.reset();
        }
        syncGazeLogState();
    }
}
