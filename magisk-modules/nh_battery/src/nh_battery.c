// SPDX-License-Identifier: GPL-2.0
/*
 * nh_battery - vlastní limit nabíjecího proudu pro Redmi Note 10 Pro (sweet).
 *
 * Přidá vlastní hlas do votable "FCC" (VOTE_MIN: platí nejnižší hlas), takže
 * tepelné omezení, JEITA ani ostatní ochrany nemůže přebít. U baterie, která
 * neprošla ověřením, nahradí pevné 2 A hlasu BATT_VERIFY_VOTER hodnotou
 * unverified_ma. Při rmmod vrátí vše do původního stavu.
 */
#include <linux/module.h>
#include <linux/moduleparam.h>
#include <linux/kernel.h>
#include <linux/kallsyms.h>

#define NH_VOTER	"NH_BATTERY_VOTER"
#define VERIFY_VOTER	"BATT_VERIFY_VOTER"
#define MIN_MA		500
#define MAX_MA		4000	/* pevný strop, konfigurací nejde zvýšit */

struct votable;

static int (*p_vote)(struct votable *v, const char *client, bool en, int val);
static struct votable *(*p_find_votable)(const char *name);
static int (*p_get_effective_result)(struct votable *v);
static const char *(*p_get_effective_client)(struct votable *v);
static int (*p_get_client_vote)(struct votable *v, const char *client);
static bool (*p_is_client_vote_enabled)(struct votable *v, const char *client);

static struct votable *fcc;
static int limit_ma = 3500;
static int unverified_ma = 3000;
static int orig_verify_ua = -1;	/* -1 = hlas ověření jsme neměnili */
static bool ready;

static bool dry_run;
module_param(dry_run, bool, 0444);
MODULE_PARM_DESC(dry_run, "1 = jen cist stav, nic nemenit");

static void nh_apply(void)
{
	if (!ready || dry_run)
		return;

	if (p_is_client_vote_enabled(fcc, VERIFY_VOTER)) {
		if (orig_verify_ua < 0)
			orig_verify_ua = p_get_client_vote(fcc, VERIFY_VOTER);
		p_vote(fcc, VERIFY_VOTER, true, unverified_ma * 1000);
	}
	p_vote(fcc, NH_VOTER, true, limit_ma * 1000);
}

static int nh_set_ma(const char *val, const struct kernel_param *kp)
{
	int ma, rc;

	rc = kstrtoint(val, 10, &ma);
	if (rc)
		return rc;
	if (ma < MIN_MA || ma > MAX_MA)
		return -ERANGE;
	*(int *)kp->arg = ma;
	nh_apply();
	return 0;
}

static const struct kernel_param_ops nh_ma_ops = {
	.set = nh_set_ma,
	.get = param_get_int,
};
module_param_cb(limit_ma, &nh_ma_ops, &limit_ma, 0644);
MODULE_PARM_DESC(limit_ma, "nejvyssi nabijeci proud v mA (500-4000)");
module_param_cb(unverified_ma, &nh_ma_ops, &unverified_ma, 0644);
MODULE_PARM_DESC(unverified_ma, "limit pro neoverenou baterii v mA (500-4000)");

static int nh_get_status(char *buf, const struct kernel_param *kp)
{
	const char *who;

	if (!ready)
		return scnprintf(buf, PAGE_SIZE, "ready=0");
	who = p_get_effective_client(fcc);
	return scnprintf(buf, PAGE_SIZE,
		"effective_ua=%d client=%s verify_vote=%d nh_vote=%d dry_run=%d",
		p_get_effective_result(fcc), who ? who : "-",
		p_is_client_vote_enabled(fcc, VERIFY_VOTER) ?
			p_get_client_vote(fcc, VERIFY_VOTER) : -1,
		p_is_client_vote_enabled(fcc, NH_VOTER) ?
			p_get_client_vote(fcc, NH_VOTER) : -1,
		dry_run);
}

static const struct kernel_param_ops nh_status_ops = {
	.get = nh_get_status,
};
module_param_cb(status, &nh_status_ops, NULL, 0444);

#ifdef NH_TEST
/* Jen testovací sestavení: napodobí neověřenou baterii (hlas 2 A). */
static int nh_simulate(const char *val, const struct kernel_param *kp)
{
	if (!ready || dry_run)
		return -EAGAIN;
	orig_verify_ua = -1;
	return p_vote(fcc, VERIFY_VOTER, val[0] == '1', 2000000);
}
static const struct kernel_param_ops nh_sim_ops = { .set = nh_simulate };
module_param_cb(simulate, &nh_sim_ops, NULL, 0200);
#endif

#define RESOLVE(fn) do {						\
	p_##fn = (void *)kallsyms_lookup_name(#fn);			\
	if (!p_##fn) {							\
		pr_err("nh_battery: chybi symbol %s\n", #fn);		\
		return -ENOENT;						\
	}								\
} while (0)

static int __init nh_battery_init(void)
{
	RESOLVE(vote);
	RESOLVE(find_votable);
	RESOLVE(get_effective_result);
	RESOLVE(get_effective_client);
	RESOLVE(get_client_vote);
	RESOLVE(is_client_vote_enabled);

	fcc = p_find_votable("FCC");
	if (!fcc) {
		pr_err("nh_battery: votable FCC nenalezen\n");
		return -ENODEV;
	}
	ready = true;
	nh_apply();
	pr_info("nh_battery: limit %d mA, neoverena %d mA, dry_run=%d\n",
		limit_ma, unverified_ma, dry_run);
	return 0;
}

static void __exit nh_battery_exit(void)
{
	ready = false;
	if (dry_run)
		return;
	if (orig_verify_ua >= 0 && p_is_client_vote_enabled(fcc, VERIFY_VOTER))
		p_vote(fcc, VERIFY_VOTER, true, orig_verify_ua);
	p_vote(fcc, NH_VOTER, false, 0);
	pr_info("nh_battery: odebran, puvodni limity obnoveny\n");
}

module_init(nh_battery_init);
module_exit(nh_battery_exit);
MODULE_LICENSE("GPL");
MODULE_DESCRIPTION("Vlastni limit nabijeciho proudu (votable FCC)");
