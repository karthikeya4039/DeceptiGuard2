# Dataset source review

Checked 2026-12-24. Public source facts below were verified against dataset
pages/cards and metadata. The four requested dataset artifacts were downloaded
unchanged into ignored `ml/data/raw/` for the Step 3a aggregate audit. No
message text is included here; the files were not merged, relabelled, or used
for training.

“Not verified” means the source pages inspected did not establish the fact.
Page-level size or provenance claims are not independent row-level audits.

## Sources

| Dataset | Licence | Size reported by source | Languages | Labels / fields | Real, synthetic, or translated? |
|---|---|---|---|---|---|
| [ScamShield dataset](https://huggingface.co/datasets/sidzzz07/scamshield-dataset) ([card](https://huggingface.co/datasets/sidzzz07/scamshield-dataset/raw/main/README.md)) | MIT, per Hugging Face card metadata. | Viewer: 85.7k rows; card describes 86,000+ samples. | Card describes English, Hindi (Devanagari), and romanized Hinglish. Metadata tags English and Hindi. | Viewer schema includes `is_scam` (0/1), `head2_scam_intent` (intent text), and `head1_social_engineering` (a multi-field annotation). The complete intent label set was not verified. | Viewer preview shows IDs with `real_` and `synth_` prefixes and `source_dataset` values including `UCI_SMS_Spam` and `Synthetic_Tier_C`; this indicates mixed attributed provenance in the preview. Counts by provenance were not verified. Whether any records are translated was not verified. |
| [Indian Cyber Scam PhoneCall Hinglish Dataset](https://huggingface.co/datasets/ysangam/Indian_Cyber_Scam_PhoneCall_Hinglish_Dataset) ([card](https://huggingface.co/datasets/ysangam/Indian_Cyber_Scam_PhoneCall_Hinglish_Dataset/raw/main/README.md)) | Apache-2.0, per Hugging Face card metadata. | Viewer: 10,000 rows; card says approximately 10,000. | Card declares English, Hindi, and Hinglish; viewer has a `language_style` field and its preview shows Hinglish. | Card describes Scam / Non-Scam; viewer schema has integer `label` plus fields including `scam_category`, `caller_type`, and `urgency_level`. Preview examples align `0` with benign and `1` with scam. | The card calls it curated but does not establish whether messages are collected, authored, or synthetic. Translation status was not verified. |
| [Hinglish Scam Text Dataset](https://huggingface.co/datasets/bolewara/hinglish-scam-text-dataset) ([card](https://huggingface.co/datasets/bolewara/hinglish-scam-text-dataset/raw/main/README.md)) | CC BY 4.0, per Hugging Face card metadata. | 3,787 examples, per card. | English and Hinglish; metadata includes `hi-Latn`. Hindi in Devanagari was not established. | `0` = benign / legitimate; `1` = scam / fraudulent. | Card says English benign/scam portions combine SMS Spam Collection data and curated text; exact counts per source are not given. It says 35 Hinglish scam and 28 Hinglish benign examples are hand-written. Whether those hand-written records are designated synthetic by the author was not verified. Translation status was not verified. |
| [UCI SMS Spam Collection](https://archive.ics.uci.edu/dataset/228/sms+spam+collection) | CC BY 4.0, per UCI. | 5,574 instances. UCI lists the `SMSSpamCollection` file as 466.7 KB and the downloadable archive as 198.6 KB. | UCI describes SMS messages and shows English examples, but does not declare a formal language field or language list on the page inspected. | `ham` and `spam` classes, shown in UCI's variable information and examples. | UCI describes a collection assembled from named message corpora, a thesis, and a public forum. It does not report synthetic or translated records; those statuses were not verified. |

## Overlap and provenance

- **ScamShield ↔ UCI:** ScamShield's viewer includes records whose
  `source_dataset` is `UCI_SMS_Spam`. This is explicit source attribution, but
  the number of such rows and exact text matches were not verified.
- **Hinglish Scam Text ↔ UCI:** Its card explicitly says its English portions
  derive in part from the SMS Spam Collection (ham and spam). This establishes
  declared source overlap, not the exact rows or count.
- **ScamShield ↔ Hinglish Scam Text:** Both declare UCI SMS Spam Collection
  provenance, so overlap is possible. Exact row-level overlap was not checked.
- **Indian Cyber Scam PhoneCall Hinglish Dataset ↔ each of the other three:**
  overlap was not verified; its card does not identify a shared source with
  them.
- No downloaded content or row-level comparison was used to determine overlap.

## Redaction limit for derived local data

For derived public-dataset files in `ml/data/`, redact phone numbers, IDs,
account numbers, OTPs, email addresses, UPI IDs, and digits in URLs. Names may
remain. This is a limited redaction, not anonymization; these files stay local
and must remain out of Git.

## Source notes

- ScamShield card metadata reports the MIT licence; its viewer preview is the
  source for the displayed row count, fields, and provenance examples.
- The Indian dataset's card metadata reports Apache-2.0. Its card and viewer
  disagree in breadth of described communication types; the table records the
  card's label description and the viewer's displayed schema rather than
  assuming every described type is present in the file.
- UCI lists donation on 2012-06-21 and DOI
  [10.24432/C5CC84](https://doi.org/10.24432/C5CC84).
