# WP-39B handoff: removing a rule keeps the merchant names

Branch `wp/39b-prompt-names`, from `main` at 282ae87. There is no brief: the lead's message is the brief.

- Done: the `remove` bullet of `SYSTEM` in `tui/budget_tui/suggest_prompts.py`. Rules may be removed or
  replaced by fewer only when the same transactions keep the same categories and the same merchant names,
  with the reason (the name is what the person reads in every list) and the case the first real run got
  wrong: a rule that names a merchant stays when the broader rule gives the category without that name.
- Nothing else changed. No test quotes the prompt; the client's tests compare what is sent with `SYSTEM`.
- Never ran the real `claude`. Open questions: none.
