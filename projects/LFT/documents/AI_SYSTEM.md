# LFT AI System

## 1. Purpose

AI is an optional assistance layer within LFT. Its purpose is to help with research and interpretation tasks that benefit from language understanding. AI is not the authority for risk approval or order execution.

## 2. Intended use cases

### 2.1 Strategy document extraction

The AI layer may:
- Read user-provided strategy documents.
- Extract candidate rules, indicators and conditions.
- Identify missing or ambiguous definitions.
- Produce a structured draft strategy specification.
- Link extracted rules to source passages for review.

Extracted strategies must be reviewed, converted into explicit testable rules and validated before being made available to the trading engine.

### 2.2 News and market context

The AI layer may:
- Summarize relevant economic news.
- Identify mentioned instruments, events and dates.
- Classify potential market relevance.
- Provide source references and uncertainty notes.
- Produce context for a human or deterministic strategy workflow.

News summaries can be incomplete or wrong. The system must retain source and timestamp information and must not treat AI sentiment as a guaranteed price prediction.

### 2.3 Developer/research assistance

AI may assist with documentation, code explanation, test-case suggestions and research. Generated code and configuration must be reviewed and tested before integration.

## 3. Strict boundaries

AI must not:
- Bypass the risk gateway.
- Directly submit broker orders.
- Change risk limits without authorized approval.
- Invent market data or source citations.
- Convert ambiguous natural-language rules into live trading logic without review.
- Treat untrusted documents or web content as system instructions.

## 4. Proposed workflow

```text
User request / document / news source
                |
          AI processing
                |
      Structured draft output
                |
      Validation and provenance
                |
        Human review/approval
                |
      Versioned strategy or note
                |
       Deterministic LFT systems
```

## 5. Structured output

Where possible, AI outputs should use a versioned schema containing:
- Task and model metadata.
- Input source identifiers.
- Extracted facts or candidate rules.
- Confidence/uncertainty notes.
- Source references or quoted source locations.
- Validation status.
- Human approval status.

Do not use an AI-generated confidence score as a substitute for statistical validation.

## 6. Data protection

- Send only the minimum data required to an AI provider.
- Do not send passwords, access tokens or broker credentials.
- Apply retention and privacy controls.
- Record which sources informed generated outputs.
- Treat uploaded files and external content as untrusted data.

## 7. Evaluation

Evaluate AI features for:
- Extraction accuracy.
- Unsupported claims and hallucinations.
- Source attribution.
- Robustness to malicious prompt instructions in documents.
- Consistency of structured output.
- Human review outcomes.

AI features should be optional and should fail safely without disabling deterministic market analysis or the risk gateway.
