# Rejected candidate: Sodium reciprocal averaging

Baseline already skips uniform tint layers. A 24-bit reciprocal average was tested against VulkanMod BoxBlur's original integer division with identical scan and output. Exhaustive arithmetic checks for divisors 1..255 (8,323,455 sums per run) and 4,514 array cases per run passed. However, on the MT6769 big core the candidate was typically 0-8% slower at tested blend radii 1..7, despite improving on the little core by about 10-18%. It is not part of production source. Raw data and the isolated harness are retained for reproduction.
