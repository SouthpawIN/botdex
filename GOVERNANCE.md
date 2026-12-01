# Publication rules — read before pushing anything

These are the standing rules for this repository and for anything Hermes builds from it. They
exist because the agent has a habit of treating "looks fine" as "is approved". It is not.

## 1. Two remotes, two meanings

    origin   private repo   botdex-dev     experimental checkpoints, pushed freely
    public   public repo    botdex         stable only, pushed only when told

The private repo is the working log: commit often, push whenever work is saved. The public repo is
a publication, not a save button.

## 2. Permission to publish is single use

- Every push to `public` needs its own permission, granted for that push.
- A permission covers exactly the thing named when it was given — one repo, one build, one change.
  It does not carry to the next commit, the next fix, or "while you're in there".
- Permission expires when the thing it was given for is done. It does not renew.
- The agent may not grant itself permission, infer it from earlier enthusiasm, treat a past yes as
  standing consent, or read silence as approval. If it is not sure it has permission, it does not
  have permission; it asks.

## 3. Stable means tested on the phone

Nothing reaches `public` that has not been built, installed on the phone and used there.

    commit (private)  ->  build  ->  install on the phone  ->  user tests it
                      ->  user says "publish this"         ->  push to public

The phone is the acceptance test. A build that compiles is not a build that works, and a screenshots
says what the agent hoped, not what the user experienced.

## 4. The agent cannot fake a grant

`checkpoint.sh public` refuses unless `.publish-grant` exists, names the exact commit being pushed,
and has not expired. That file is written by the user, never by the agent. It is deleted when used,
so one grant cannot publish twice. If the grant is missing, the correct move is to ask — not to
create the file, not to push the private branch to public "temporarily", not to move a tag.

## 5. Secrets never enter either repo

No keystore, no model weights, no session tokens, no screenshots of a logged-in screen. `.gitignore`
is the enforcement, but the rule is: if it authenticates, it is not committed.

## 6. Where the user is, is where the prompt goes

When a permission has to be asked for — a login, a device code, a publish grant — ask on the
channel the prompt came from (`HERMES_SESSION_PLATFORM` + session id), never on an assumed device.
The user moves between the Fold, the desk and the Mac; the answer must arrive on the one in hand.
