(() => {
	"use strict";

	document.body.classList.add("has-js");

	const nav = document.getElementById("operator-primary-nav");
	const toggle = document.querySelector(".operator-nav-toggle");
	if (!nav || !toggle) {
		return;
	}

	const desktopQuery = window.matchMedia("(min-width: 981px)");

	const setOpen = (open) => {
		nav.classList.toggle("is-open", open);
		toggle.setAttribute("aria-expanded", open ? "true" : "false");
		toggle.setAttribute("aria-label", open ? "메뉴 닫기" : "메뉴 열기");
	};

	setOpen(false);

	toggle.addEventListener("click", () => {
		const isOpen = nav.classList.contains("is-open");
		setOpen(!isOpen);
	});

	document.addEventListener("keydown", (event) => {
		if (event.key === "Escape" && nav.classList.contains("is-open")) {
			setOpen(false);
			toggle.focus();
		}
	});

	desktopQuery.addEventListener("change", (event) => {
		if (event.matches) {
			setOpen(false);
		}
	});
})();
