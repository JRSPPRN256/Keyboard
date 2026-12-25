# キー配列の評価

物理キーボード用とスワイプ用のキー配列を，ジャンル別の文章で評価し，よりよい配列を探すプログラムです．結果は [report.md](report.md) にまとめています．

## 使い方

Node.js 20 以上だけで動きます．コーパスと打鍵の記録はリポジトリに入っていません（[DATA.md](DATA.md)）．

```
npm test                                      # テスト（データは不要）
node check_corpus.mjs <corpus_genre>          # コーパスの形式の確認
node run_physical.mjs --corpus <corpus_genre> --record <運指の記録.json> --taps <連打の記録のフォルダ>
node run_swipe.mjs near   --corpus <corpus_genre> --dictionary <dict-src>
node run_swipe.mjs search --corpus <corpus_genre> --dictionary <dict-src>
node run_swipe.mjs rank   --corpus <corpus_genre> --dictionary <dict-src>
node run_swipe.mjs test   --corpus <corpus_genre> --dictionary <dict-src>
node summarize.mjs                            # results/ からジャンル別の結果をまとめる
```

`<dict-src>` は，IME の `android-ime/tools/fetch_sources.py` がダウンロードする辞書のフォルダです．スワイプの計算は，PC を使い続けられるように，全体の3分の1のスレッドだけを使います．

## ファイル

| ファイル | 内容 |
|---|---|
| `report.md` | 結果と，その前提 |
| `results_genre.json` | ジャンル別の結果 |
| `results/` | すべての数値 |
| `DATA.md` | コーパスのジャンルと比率，打鍵の記録の説明 |
| `src/motor.mjs`，`src/fingering.mjs` | 物理配列：実際の運指と打鍵時間から作ったモデル |
| `src/physical.mjs` | 物理配列：同指連打などの一般的な指標 |
| `src/swipe.mjs` | スワイプ：なぞる時間のモデル |
| `src/decoder.mjs`，`src/dictionary.mjs` | スワイプ：IME と同じ辞書と採点による認識の模擬 |
| `src/risk.mjs`，`src/optimize.mjs` | スワイプ：誤認識の速い見積もりと，配列の探索 |
