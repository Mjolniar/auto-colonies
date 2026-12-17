# Sequence

The Sequence page is for building things your way across the whole empire. Open the Autopilot panel at any colony and click Sequence. It has three views, Steps, Colonies and Limits.

## Steps

A step is one building for all of your Approve and Auto colonies. They go up in the order of the list, without asking you about each one.

| Choice | What it does |
|---|---|
| Size | The step is only for colonies of this size and up. |
| Goal | The step is only for colonies with this goal, or for all of them. |
| Build | It gets built, or upgraded to, as soon as there's money for it. If it's an upgrade, the building before it goes up first. You can turn this off for a step that only hands out cores or improvements. |
| Core | It gets an AI core as soon as one is in Autopilot Storage. You pick Alpha, Beta, Gamma or the best one you've got. |
| Improve | It gets improved with story points, as long as the Story points setting lets the Autopilot spend them. |
| Up, Down, Remove | The order of the list, and taking a step out. Buildings that are already up stay. |

Each step shows how many colonies have it, how many are building it and how many can't build it yet. If a colony can't build one, the next step goes instead.

Sample list puts a full list on the page that uses every choice in the table at least once, so you can see how one looks and change it from there. Buildings that take up an industry slot are split up by goal in it, and buildings from mods you don't have are left out.

The setting has three options:
- Off: your steps wait. Queues still run.
- First: your steps go up first, then the Autopilot picks the rest. Adding your first step turns this on.
- Only: your steps and queues are the only things it builds, and defenses still go up in a siege. If you've got no steps and no queue, it builds its own picks.

## Colonies

Every colony is listed with its goal, its mode, what's next and why it's waiting. You can filter by goal, size, mode, missing steps, queues or colonies you left out, and search by colony or system name.

Select as many as you want, then:
- Queue building: it's built at each one ahead of the steps. This works on Advisor colonies too, and it's paid from everything you have over the credit reserve.
- Clear queue, Set goal and Set mode do it for all of them at once.
- A building you queued is kept once it's up, the same as one from a step. If its mod is gone, it drops out of the queue.
- Leave out: the steps skip these colonies. Put back in undoes it.
- Copy to steps: it makes steps out of what's built there.

## Limits

A limit is for a building you want less of, or none of. Click Add building, pick it, and choose one of these:

| Limit | What it does |
|---|---|
| Never | It isn't built at any colony. |
| One a star system | One of your colonies in each star system can have it. |
| One in all | One of your colonies can have it. |

Both the Autopilot's own picks and your steps keep to them, and they work with the Sequence setting Off too. A building that's still going up counts, and so does one it was upgraded into. Buildings that are already up stay, and you can still go past a limit by queueing the building at a colony or building it yourself.

## Other campaigns

Save list keeps your steps and limits outside of the save, and Load saved list puts them into another one. A new game has Sequence mode in its first pop-up, where you can start with your saved list, a starter list or an empty one.

## Rules it keeps

- The credit reserve isn't spent. Steps also keep to the month's budget and the new upkeep cap.
- A build that would take a colony under the stability floor waits.
- Locked buildings are left alone, and if you take a building down yourself, the steps won't put it back for a year. Queue it if you want it back sooner.
- AI cores keep to the AI cores setting, so a colony that's at its inspection limit waits for its core. Best on hand follows your Alpha cores setting, and a step that says Alpha places an Alpha anyway.
- A step leaves out the colonies where one of your limits is in the way.
- Buildings from mods work as long as the build menu has them, even ones the Autopilot normally leaves to you.
